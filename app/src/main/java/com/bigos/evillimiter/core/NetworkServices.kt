/*
 * Networking services ported from evillimiter-ng:
 *   HostScanner      <- networking/scan.py
 *   ArpSpoofer       <- networking/spoof.py
 *   BandwidthMonitor <- networking/monitor.py
 *   HostWatcher      <- networking/watch.py
 *
 * The raw-packet work is delegated to the native engine (libellcore.so),
 * driven over stdin/stdout.
 */
package com.bigos.evillimiter.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** ---- Host discovery -------------------------------------------------- */
class HostScanner(
    private val binaryPath: String,
    private val env: NetEnv,
    private val context: Context,
) {
    @Volatile
    var intensity: Int = ScanIntensity.NORMAL

    private fun timeoutMs(): Int = when (intensity) {
        ScanIntensity.QUICK -> 2000
        ScanIntensity.INTENSE -> 10000
        else -> 3000
    }

    /**
     * Blocking scan over [ipRange]. Device names are resolved (NetBIOS / mDNS
     * / reverse-DNS, see [HostNameResolver]) for every discovered host in
     * parallel, so an unresponsive host's lookup timeout doesn't serialize
     * onto the rest of the scan.
     */
    fun scan(ipRange: List<String>): List<Host> {
        if (ipRange.isEmpty()) return emptyList()
        val found = LinkedHashMap<String, String>() // ip -> mac
        val lock = Object()
        val args = mutableListOf("scan", env.interfaceName, env.localIp, env.localMac, timeoutMs().toString())
        args.addAll(ipRange)
        val proc = NativeProcess.launch(
            binaryPath, args,
            onLine = { line ->
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 2 && NetUtils.validateIp(parts[0]) && NetUtils.validateMac(parts[1])) {
                    synchronized(lock) { found[parts[0]] = parts[1].lowercase() }
                }
            },
            onExit = { synchronized(lock) { lock.notifyAll() } },
        ) ?: return emptyList()

        synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs() + 2000
            while (proc.alive && System.currentTimeMillis() < deadline) lock.wait(500)
        }
        proc.stop()

        if (found.isEmpty()) return emptyList()
        val nameExecutor = Executors.newFixedThreadPool(found.size.coerceIn(1, 16))
        return try {
            found.entries
                .map { (ip, mac) -> nameExecutor.submit<Host> { Host(ip, mac, HostNameResolver.resolve(context, ip)) } }
                .map { it.get() }
        } finally {
            nameExecutor.shutdown()
        }
    }
}

/** ---- ARP spoofing (man-in-the-middle) -------------------------------- */
class ArpSpoofer(
    private val binaryPath: String,
    private val env: NetEnv,
) {
    private var proc: NativeProcess? = null
    private val hosts = ConcurrentHashMap.newKeySet<Host>()

    @Synchronized
    fun start() {
        if (proc?.alive == true) return
        proc = NativeProcess.launch(
            binaryPath,
            listOf("spoof", env.interfaceName, env.localMac, env.gatewayIp, env.gatewayMac),
        )
        // re-arm any hosts that were added before (re)start
        hosts.forEach { proc?.send("add ${it.ip} ${it.mac}") }
    }

    @Synchronized
    fun stop() {
        proc?.stop()
        proc = null
    }

    fun add(host: Host) {
        hosts.add(host)
        proc?.send("add ${host.ip} ${host.mac}")
        host.spoofed = true
    }

    fun remove(host: Host, restore: Boolean = true) {
        hosts.remove(host)
        proc?.send((if (restore) "restore" else "del") + " ${host.ip} ${host.mac}")
        host.spoofed = false
    }
}

/** ---- Bandwidth monitor ----------------------------------------------- */
class BandwidthMonitor(
    private val binaryPath: String,
    private val env: NetEnv,
) {
    class Result {
        var uploadRate by mutableStateOf(BitRate())
        var uploadTotalSize by mutableStateOf(ByteValue())
        var uploadTotalCount by mutableStateOf(0L)
        var downloadRate by mutableStateOf(BitRate())
        var downloadTotalSize by mutableStateOf(ByteValue())
        var downloadTotalCount by mutableStateOf(0L)
        internal var lastEmit = System.currentTimeMillis()
    }

    private val results = ConcurrentHashMap<Host, Result>()
    private var proc: NativeProcess? = null

    @Synchronized
    fun start() {
        if (proc?.alive == true) return
        proc = NativeProcess.launch(
            binaryPath, listOf("sniff", env.interfaceName),
            onLine = { line -> onSample(line) },
        )
        results.keys.forEach { proc?.send("add ${it.ip}") }
    }

    @Synchronized
    fun stop() {
        proc?.stop()
        proc = null
    }

    fun add(host: Host) {
        results.putIfAbsent(host, Result())
        proc?.send("add ${host.ip}")
    }

    fun remove(host: Host) {
        results.remove(host)
        proc?.send("del ${host.ip}")
    }

    fun replace(old: Host, new: Host) {
        val r = results.remove(old) ?: Result()
        results[new] = r
        proc?.send("del ${old.ip}")
        proc?.send("add ${new.ip}")
    }

    fun get(host: Host): Result? = results[host]

    fun monitored(): Set<Host> = results.keys.toSet()

    // native line: "<ip> <up_bytes> <up_pkts> <down_bytes> <down_pkts>" (deltas / 500ms)
    private fun onSample(line: String) {
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 5) return
        val ip = p[0]
        val upB = p[1].toLongOrNull() ?: return
        val upP = p[2].toLongOrNull() ?: return
        val downB = p[3].toLongOrNull() ?: return
        val downP = p[4].toLongOrNull() ?: return

        val host = results.keys.firstOrNull { it.ip == ip } ?: return
        val r = results[host] ?: return
        val now = System.currentTimeMillis()
        val elapsed = ((now - r.lastEmit).coerceAtLeast(1)).toDouble() / 1000.0
        r.lastEmit = now

        r.uploadTotalSize = ByteValue(r.uploadTotalSize.value + upB)
        r.uploadTotalCount += upP
        r.downloadTotalSize = ByteValue(r.downloadTotalSize.value + downB)
        r.downloadTotalCount += downP
        r.uploadRate = BitRate((upB * 8 / elapsed).toLong())
        r.downloadRate = BitRate((downB * 8 / elapsed).toLong())
    }
}

/** ---- Reconnect watcher ----------------------------------------------- */
class HostWatcher(
    private val scanner: HostScanner,
    private val defaultRange: List<String>,
) {
    data class LogEntry(val oldMac: String, val oldIp: String, val newIp: String, val time: String)

    val hosts = ConcurrentHashMap.newKeySet<Host>()
    val log = mutableListOf<LogEntry>()

    @Volatile var interval: Int = 45 // seconds
    @Volatile var range: List<String>? = null
    @Volatile var intensity: Int = ScanIntensity.NORMAL

    fun add(host: Host) { hosts.add(host); host.watched = true }
    fun remove(host: Host) { hosts.remove(host); host.watched = false }

    /** Perform one reconnect-detection pass. Returns map old -> new host. */
    fun scanForReconnects(): Map<Host, Host> {
        val current = hosts.toList()
        if (current.isEmpty()) return emptyMap()
        scanner.intensity = intensity
        val scanned = scanner.scan(range ?: defaultRange)
        val result = LinkedHashMap<Host, Host>()
        for (h in current) {
            for (s in scanned) {
                if (h.mac == s.mac && h.ip != s.ip) {
                    s.name = h.name
                    result[h] = s
                }
            }
        }
        return result
    }
}
