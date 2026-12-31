/*
 * Domain model for the Evil Limiter Android engine.
 * Ported from evillimiter-ng (GPL-2.0-only) by KevinCrrl and contributors:
 *   networking/host.py, networking/limit.py (Direction),
 *   networking/utils.py (BitRate, ByteValue).
 */
package com.bigos.evillimitter.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A discovered or manually added host on the LAN. */
class Host(
    ip: String,
    val mac: String,
    name: String? = null,
) {
    // Observable so Compose recomposes when status changes.
    var ip: String by mutableStateOf(ip)
    var name: String? by mutableStateOf(name)
    var spoofed: Boolean by mutableStateOf(false)
    var limited: Boolean by mutableStateOf(false)
    var blocked: Boolean by mutableStateOf(false)
    var watched: Boolean by mutableStateOf(false)

    // Equality follows the Python model: hosts are equal when their IP matches.
    override fun equals(other: Any?): Boolean = other is Host && other.ip == ip
    override fun hashCode(): Int = ip.hashCode()
}

/** Traffic direction bitmask. Mirrors networking/limit.py Direction. */
object Direction {
    const val NONE = 0
    const val OUTGOING = 1 // upload
    const val INCOMING = 2 // download
    const val BOTH = 3

    fun pretty(direction: Int): String = when (direction) {
        OUTGOING -> "upload"
        INCOMING -> "download"
        BOTH -> "upload / download"
        else -> "-"
    }
}

class BitError(message: String) : Exception(message)
class ByteValueError(message: String) : Exception(message)

/** A bandwidth rate expressed in bits/s, with kbit/mbit/gbit formatting. */
class BitRate(val rate: Long = 0) {
    override fun toString(): String {
        var r = rate.toDouble()
        var counter = 0
        while (true) {
            if (r >= 1000) {
                r /= 1000
                counter++
            } else {
                val unit = when (counter) {
                    0 -> "bit"
                    1 -> "kbit"
                    2 -> "mbit"
                    3 -> "gbit"
                    else -> throw BitError("Bitrate limit exceeded")
                }
                return "${r.toLong()}$unit"
            }
            if (counter > 3) throw BitError("Bitrate limit exceeded")
        }
    }

    companion object {
        fun fromRateString(s: String): BitRate = BitRate(bitValue(s))

        private fun bitValue(rateString: String): Long {
            var number = 0L
            var offset = 0
            for (c in rateString) {
                if (c.isDigit()) {
                    number = number * 10 + (c - '0')
                    offset++
                } else break
            }
            return when (rateString.substring(offset).lowercase()) {
                "bit" -> number
                "kbit" -> number * 1000
                "mbit" -> number * 1000 * 1000
                "gbit" -> number * 1000L * 1000 * 1000
                else -> throw BitError("Invalid bitrate")
            }
        }
    }
}

/** A byte quantity with b/kb/mb/gb/tb formatting (1024-based). */
class ByteValue(val value: Long = 0) {
    override fun toString(): String {
        var v = value.toDouble()
        var counter = 0
        while (true) {
            if (v >= 1024) {
                v /= 1024
                counter++
            } else {
                val unit = when (counter) {
                    0 -> "b"
                    1 -> "kb"
                    2 -> "mb"
                    3 -> "gb"
                    4 -> "tb"
                    else -> throw ByteValueError("Byte value limit exceeded")
                }
                return "${v.toLong()}$unit"
            }
            if (counter > 4) throw ByteValueError("Byte value limit exceeded")
        }
    }
}

object ScanIntensity {
    const val QUICK = 1
    const val NORMAL = 2
    const val INTENSE = 3
}

/** Resolved network environment required before the engine can run. */
data class NetEnv(
    val interfaceName: String,
    val localIp: String,
    val localMac: String,
    val gatewayIp: String,
    val gatewayMac: String,
    val netmask: String,
)

/** Validation helpers mirroring networking/utils.py. */
object NetUtils {
    private val IP_RE = Regex("""^(\d{1,3}\.){3}(\d{1,3})$""")
    private val MAC_RE = Regex("""^([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}$""")

    fun validateIp(ip: String): Boolean = IP_RE.matches(ip)
    fun validateMac(mac: String): Boolean = MAC_RE.matches(mac)

    /** Expand "a.b.c.d/nn" or "start-end" into a list of host IPs. */
    fun parseRange(range: String): List<String>? = try {
        if ("-" in range) {
            val (a, b) = range.split("-", limit = 2)
            ipRange(a.trim(), b.trim())
        } else if ("/" in range) {
            val (base, bitsStr) = range.split("/", limit = 2)
            cidrRange(base.trim(), bitsStr.trim().toInt())
        } else {
            if (validateIp(range)) listOf(range) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun ipToLong(ip: String): Long {
        val p = ip.split(".").map { it.toLong() }
        require(p.size == 4 && p.all { it in 0..255 })
        return (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
    }

    private fun longToIp(v: Long): String =
        "${(v shr 24) and 0xff}.${(v shr 16) and 0xff}.${(v shr 8) and 0xff}.${v and 0xff}"

    private fun ipRange(a: String, b: String): List<String> {
        val start = ipToLong(a)
        val end = ipToLong(b)
        return (start..end).map { longToIp(it) }
    }

    fun cidrRange(base: String, bits: Int): List<String> {
        val baseLong = ipToLong(base)
        val mask = if (bits == 0) 0L else (-1L shl (32 - bits)) and 0xffffffffL
        val network = baseLong and mask
        val broadcast = network or (mask.inv() and 0xffffffffL)
        // Usable hosts (exclude network & broadcast for /xx < 31).
        return if (bits >= 31) {
            (network..broadcast).map { longToIp(it) }
        } else {
            ((network + 1) until broadcast).map { longToIp(it) }
        }
    }

    /** Convert a dotted netmask (255.255.255.0) to a prefix length. */
    fun netmaskToBits(netmask: String): Int {
        val v = ipToLong(netmask)
        return java.lang.Long.bitCount(v and 0xffffffffL)
    }
}
