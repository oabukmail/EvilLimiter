/*
 * Best-effort device-name resolution for hosts discovered by scan.
 *
 * Plain reverse DNS (what evillimiter-ng's gethostbyaddr() does on Linux)
 * only works on LANs whose router publishes DHCP-leased hostnames in its
 * resolver, which most consumer routers don't. Real devices overwhelmingly
 * still *do* announce a name locally via NetBIOS (Windows/SMB/many IoT
 * devices) or mDNS/Bonjour (Android, iOS, macOS, Chromecast, printers), so
 * both are queried directly here, racing against the DNS lookup, and
 * whichever answers first with a usable name wins.
 */
package com.bigos.evillimiter.core

import android.content.Context
import android.net.wifi.WifiManager
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

object HostNameResolver {

    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "hostname-resolve").apply { isDaemon = true }
    }

    /**
     * Resolve [ip]'s device name, or "" if nothing answered within
     * [timeoutMs]. [context] is used to hold a multicast lock while the mDNS
     * query is outstanding (Android drops inbound multicast on Wi-Fi by
     * default for power saving).
     */
    fun resolve(context: Context, ip: String, timeoutMs: Long = 900): String {
        val netbios = pool.submitCatching { netbiosName(ip) }
        val mdns = pool.submitCatching { mdnsName(context, ip) }
        val dns = pool.submitCatching { reverseDnsName(ip) }
        val deadline = System.currentTimeMillis() + timeoutMs
        var result = ""
        for (f in listOf(netbios, mdns, dns)) {
            val left = (deadline - System.currentTimeMillis()).coerceAtLeast(0)
            val r = try { f.get(left, TimeUnit.MILLISECONDS) } catch (e: Exception) { null }
            if (!r.isNullOrBlank()) { result = r; break }
        }
        netbios.cancel(true); mdns.cancel(true); dns.cancel(true)
        return result
    }

    private fun <T> java.util.concurrent.ExecutorService.submitCatching(block: () -> T?): Future<T?> =
        submit(Callable { runCatching(block).getOrNull() })

    // ---- reverse DNS (last resort; depends on the router's resolver) -----

    private fun reverseDnsName(ip: String): String? {
        val n = InetAddress.getByName(ip).canonicalHostName
        return if (n == ip) null else n.removeSuffix(".")
    }

    // ---- NetBIOS name service (NBSTAT node-status query, UDP/137) --------

    private fun netbiosName(ip: String): String? {
        DatagramSocket().use { sock ->
            sock.soTimeout = 600
            val query = buildNbstatQuery()
            sock.send(DatagramPacket(query, query.size, InetAddress.getByName(ip), 137))
            val buf = ByteArray(1024)
            val packet = DatagramPacket(buf, buf.size)
            sock.receive(packet)
            return parseNbstatResponse(buf, packet.length)
        }
    }

    private fun buildNbstatQuery(): ByteArray {
        // Header: TID, flags=0 (standard query), QDCOUNT=1, AN/NS/AR=0.
        val header = byteArrayOf(0x13, 0x37, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0)
        // Wildcard NBSTAT name "*", padded with 0x00, first-level encoded.
        val encodedName = encodeNbtName("*", 0x00)
        val tail = byteArrayOf(0x00, 0x00, 0x21, 0x00, 0x01) // null term, QTYPE=NBSTAT, QCLASS=IN
        return header + byteArrayOf(0x20) + encodedName + tail
    }

    private fun encodeNbtName(name: String, padByte: Byte): ByteArray {
        val raw = ByteArray(16) { padByte }
        val bytes = name.toByteArray(Charsets.US_ASCII)
        for (i in bytes.indices) if (i < 16) raw[i] = bytes[i]
        val encoded = ByteArray(32)
        for (i in 0 until 16) {
            val b = raw[i].toInt() and 0xFF
            encoded[i * 2] = ('A'.code + (b shr 4)).toByte()
            encoded[i * 2 + 1] = ('A'.code + (b and 0x0F)).toByte()
        }
        return encoded
    }

    /** Parses an NBSTAT response, returning the first unique workstation name. */
    private fun parseNbstatResponse(buf: ByteArray, len: Int): String? {
        if (len < 12) return null
        val ancount = u16(buf, 6)
        if (ancount < 1) return null
        val qdcount = u16(buf, 4)
        var offset = 12
        repeat(qdcount) { offset = skipDnsName(buf, offset) + 4 }
        offset = skipDnsName(buf, offset) // answer name
        offset += 2 + 2 + 4 // type + class + ttl
        if (offset + 2 > len) return null
        offset += 2 // rdlength
        val rdataStart = offset
        if (rdataStart >= len) return null
        val numNames = buf[rdataStart].toInt() and 0xFF
        var p = rdataStart + 1
        repeat(numNames) {
            if (p + 18 > len) return@repeat
            val suffix = buf[p + 15].toInt() and 0xFF
            val flags = u16(buf, p + 16)
            val isGroup = (flags and 0x8000) != 0
            if (!isGroup && suffix == 0x00) {
                val name = String(buf, p, 15, Charsets.US_ASCII).trim().trimEnd('\u0000')
                if (name.isNotBlank()) return name
            }
            p += 18
        }
        return null
    }

    // ---- mDNS reverse PTR query (UDP/5353 multicast, 224.0.0.251) --------

    private fun mdnsName(context: Context, ip: String): String? {
        val parts = ip.split(".")
        if (parts.size != 4) return null
        val reverseName = "${parts[3]}.${parts[2]}.${parts[1]}.${parts[0]}.in-addr.arpa"

        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("evillimiter-mdns")?.apply { setReferenceCounted(true) }
        lock?.acquire()
        try {
            val group = InetAddress.getByName("224.0.0.251")
            // Responders multicast their reply back to 224.0.0.251:5353 (no
            // unicast-response bit is set in the query below), so the socket
            // must actually be bound to port 5353 and joined to that group,
            // not just a throwaway ephemeral-port socket sending into it.
            // reuseAddress lets every concurrent per-host lookup share the
            // port, which all multicast receivers on one device must do.
            val sock = MulticastSocket(null)
            try {
                sock.reuseAddress = true
                sock.bind(InetSocketAddress(5353))
                sock.soTimeout = 200
                sock.joinGroup(group)
                try {
                    val query = buildMdnsPtrQuery(reverseName)
                    sock.send(DatagramPacket(query, query.size, group, 5353))
                    val deadline = System.currentTimeMillis() + 600
                    while (System.currentTimeMillis() < deadline) {
                        val buf = ByteArray(2048)
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(packet)
                        } catch (e: SocketTimeoutException) {
                            break
                        }
                        val name = parseMdnsPtrResponse(buf, packet.length, reverseName)
                        if (!name.isNullOrBlank()) return name
                    }
                    return null
                } finally {
                    runCatching { sock.leaveGroup(group) }
                }
            } finally {
                sock.close()
            }
        } finally {
            lock?.release()
        }
    }

    private fun buildMdnsPtrQuery(name: String): ByteArray {
        val header = byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0)
        val encodedName = encodeDnsLabels(name)
        val tail = byteArrayOf(0x00, 0x0C, 0x00, 0x01) // QTYPE=PTR(12), QCLASS=IN(1)
        return header + encodedName + tail
    }

    private fun encodeDnsLabels(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        for (label in name.split(".")) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        return out.toByteArray()
    }

    /**
     * Parses an mDNS response, returning the PTR target only if the answer's
     * own name matches [expectedName] (the reverse-IP name we queried for).
     *
     * All concurrent per-host lookups share one socket bound to 224.0.0.251:
     * 5353 (multicast replies can only be received by joining that group/
     * port, and every socket joined to it on the device sees every reply,
     * not just the one it asked for), so without this check any host's
     * response would satisfy every other host's lookup racing against it.
     */
    private fun parseMdnsPtrResponse(buf: ByteArray, len: Int, expectedName: String): String? {
        if (len < 12) return null
        val qdcount = u16(buf, 4)
        val ancount = u16(buf, 6)
        if (ancount < 1) return null
        var offset = 12
        repeat(qdcount) { offset = readDnsName(buf, offset).second + 4 }
        repeat(ancount) {
            if (offset >= len) return null
            val (answerName, nameEnd) = readDnsName(buf, offset)
            offset = nameEnd
            if (offset + 10 > len) return null
            val type = u16(buf, offset)
            offset += 2 + 2 + 4 // type + class + ttl
            val rdlength = u16(buf, offset)
            offset += 2
            if (type == 12 && offset + rdlength <= len && answerName.equals(expectedName, ignoreCase = true)) { // PTR
                val target = readDnsName(buf, offset).first
                val clean = target.removeSuffix(".local").removeSuffix(".")
                if (clean.isNotBlank()) return clean
            }
            offset += rdlength
        }
        return null
    }

    /** Reads a (possibly compressed) DNS name at [start]; returns (name, nextOffset). */
    private fun readDnsName(buf: ByteArray, start: Int): Pair<String, Int> {
        val labels = mutableListOf<String>()
        var offset = start
        var endOffset = -1
        var hops = 0
        while (offset < buf.size) {
            val len = buf[offset].toInt() and 0xFF
            if (len == 0) {
                if (endOffset < 0) endOffset = offset + 1
                break
            }
            if (len and 0xC0 == 0xC0) {
                if (offset + 1 >= buf.size || ++hops > 20) break
                val pointer = ((len and 0x3F) shl 8) or (buf[offset + 1].toInt() and 0xFF)
                if (endOffset < 0) endOffset = offset + 2
                offset = pointer
                continue
            }
            val labelStart = offset + 1
            val labelEnd = labelStart + len
            if (labelEnd > buf.size) break
            labels += String(buf, labelStart, len, Charsets.US_ASCII)
            offset = labelEnd
        }
        return labels.joinToString(".") to (if (endOffset >= 0) endOffset else offset)
    }

    /** Skips a (possibly compressed) DNS name at [start] without decoding it. */
    private fun skipDnsName(buf: ByteArray, start: Int): Int {
        var offset = start
        while (offset < buf.size) {
            val len = buf[offset].toInt() and 0xFF
            if (len == 0) return offset + 1
            if (len and 0xC0 == 0xC0) return offset + 2
            offset += 1 + len
        }
        return offset
    }

    private fun u16(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
}
