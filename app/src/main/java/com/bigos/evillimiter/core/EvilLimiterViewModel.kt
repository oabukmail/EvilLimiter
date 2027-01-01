/*
 * CoreLimiter, ported from lib/manager.py (CoreLimiter) and the main menu
 * command handlers (menus/main_menu.py), exposed as an AndroidViewModel for a
 * Compose UI instead of a CLI.
 */
package com.bigos.evillimiter.core

import android.app.Application
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class EngineState {
    data object Uninitialized : EngineState()
    data object Initializing : EngineState()
    data class Ready(val env: NetEnv, val tcAvailable: Boolean) : EngineState()
    data class Error(val message: String) : EngineState()
}

class EvilLimiterViewModel(app: Application) : AndroidViewModel(app) {

    var engineState by mutableStateOf<EngineState>(EngineState.Uninitialized)
        private set
    var rootAvailable by mutableStateOf<Boolean?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set

    /** Auto-detected network configuration shown on the setup screen. */
    var detectedConfig by mutableStateOf<NetEnv?>(null)
        private set
    var detecting by mutableStateOf(false)
        private set
    var detectError by mutableStateOf<String?>(null)
        private set

    val hosts: SnapshotStateList<Host> = mutableStateListOf()
    val logLines: SnapshotStateList<String> = mutableStateListOf()

    private val binaryPath: String =
        NativeProcess.binaryPath(app.applicationInfo.nativeLibraryDir)

    private var env: NetEnv? = null
    private var scanner: HostScanner? = null
    private var spoofer: ArpSpoofer? = null
    private var monitor: BandwidthMonitor? = null
    private var limiter: Limiter? = null
    private var watcher: HostWatcher? = null
    private var watchJob: Job? = null
    private var iprange: List<String> = emptyList()

    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm a", Locale.US)

    fun log(msg: String) {
        logLines.add(0, msg)
        if (logLines.size > 200) logLines.removeAt(logLines.size - 1)
    }

    fun checkRoot() {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { RootShell.isRootAvailable() }
            rootAvailable = r
            if (!r) log("ERROR: root (su) not available. This app requires a rooted device.")
            else detectConfig()
        }
    }

    /**
     * Resolve the network environment for display on the setup screen without
     * initializing the engine. Safe to re-run (e.g. after reconnecting Wi-Fi).
     */
    fun detectConfig() {
        if (detecting) return
        detecting = true
        detectError = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (!RootShell.isRootAvailable()) EnvResult.Err("Root access denied.")
                else NetEnvResolver.resolve(getApplication(), binaryPath)
            }
            when (result) {
                is EnvResult.Ok -> { detectedConfig = result.env; detectError = null }
                is EnvResult.Err -> { detectError = result.message }
            }
            detecting = false
        }
    }

    // ---- initialization (mirrors process_arguments + Engine.initialize) ----
    fun initialize(
        ifaceOverride: String? = null,
        gatewayIpOverride: String? = null,
        gatewayMacOverride: String? = null,
        netmaskOverride: String? = null,
    ) {
        if (engineState is EngineState.Initializing) return
        engineState = EngineState.Initializing
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (!RootShell.isRootAvailable()) return@withContext EngineState.Error("Root access denied.")
                when (val r = NetEnvResolver.resolve(
                    getApplication(), binaryPath,
                    ifaceOverride?.ifEmptyNull(), gatewayIpOverride?.ifEmptyNull(),
                    gatewayMacOverride?.ifEmptyNull(), netmaskOverride?.ifEmptyNull(),
                )) {
                    is EnvResult.Err -> EngineState.Error(r.message)
                    is EnvResult.Ok -> {
                        val e = r.env
                        val fwd = Engine.initialize(e.interfaceName)
                        if (!fwd) return@withContext EngineState.Error("IP forwarding could not be enabled.")
                        val tcOk = RootShell.exec("tc qdisc show dev ${e.interfaceName}").stdout.contains("htb")
                        setupServices(e)
                        EngineState.Ready(e, tcOk)
                    }
                }
            }
            engineState = result
            when (result) {
                is EngineState.Ready -> {
                    log("OK: interface ${result.env.interfaceName}, gateway ${result.env.gatewayIp} (${result.env.gatewayMac})")
                    if (!result.tcAvailable) log("WARN: `tc`/HTB unavailable — bandwidth limiting may not work, but block still will.")
                }
                is EngineState.Error -> log("ERROR: ${result.message}")
                else -> {}
            }
        }
    }

    private fun setupServices(e: NetEnv) {
        env = e
        iprange = NetUtils.cidrRange(e.gatewayIp, NetUtils.netmaskToBits(e.netmask))
        val sc = HostScanner(binaryPath, e, getApplication())
        scanner = sc
        spoofer = ArpSpoofer(binaryPath, e).also { it.start() }
        monitor = BandwidthMonitor(binaryPath, e).also { it.start() }
        limiter = Limiter(e.interfaceName)
        watcher = HostWatcher(sc, iprange)
        startWatchLoop()
    }

    // ---- scan ----
    fun scan(rangeStr: String? = null, intensity: Int = ScanIntensity.NORMAL) {
        val sc = scanner ?: return
        if (scanning) return
        val range = if (rangeStr.isNullOrBlank()) iprange else NetUtils.parseRange(rangeStr)
        if (range == null) { log("ERROR: invalid IP range."); return }
        scanning = true
        viewModelScope.launch {
            // free existing before rescanning
            withContext(Dispatchers.IO) { hosts.toList().forEach { freeHostBlocking(it) } }
            sc.intensity = intensity
            val found = withContext(Dispatchers.IO) { sc.scan(range) }
            hosts.clear()
            hosts.addAll(found)
            scanning = false
            log("OK: ${found.size} hosts discovered.")
        }
    }

    // ---- limit / block / free ----
    fun limit(targets: List<Host>, rateStr: String, upload: Boolean, download: Boolean) {
        val lim = limiter ?: return
        val sp = spoofer ?: return
        val mon = monitor ?: return
        val rate = try { BitRate.fromRateString(rateStr) } catch (e: BitError) { log("ERROR: invalid rate."); return }
        val dir = direction(upload, download)
        viewModelScope.launch(Dispatchers.IO) {
            targets.forEach { h ->
                sp.add(h); lim.limit(h, dir, rate); mon.add(h)
                log("OK: ${h.ip} ${Direction.pretty(dir)} limited to $rate.")
            }
        }
    }

    fun block(targets: List<Host>, upload: Boolean, download: Boolean) {
        val lim = limiter ?: return
        val sp = spoofer ?: return
        val mon = monitor ?: return
        val dir = direction(upload, download)
        viewModelScope.launch(Dispatchers.IO) {
            targets.forEach { h ->
                if (!h.spoofed) sp.add(h)
                lim.block(h, dir); mon.add(h)
                log("OK: ${h.ip} ${Direction.pretty(dir)} blocked.")
            }
        }
    }

    fun free(targets: List<Host>) {
        viewModelScope.launch(Dispatchers.IO) {
            targets.forEach { freeHostBlocking(it); log("OK: ${it.ip} freed.") }
        }
    }

    private fun freeHostBlocking(host: Host) {
        if (host.spoofed) {
            spoofer?.remove(host)
            limiter?.unlimit(host, Direction.BOTH)
            monitor?.remove(host)
            watcher?.remove(host)
        }
    }

    fun statusOf(host: Host): String = limiter?.prettyStatus(host) ?: "Free"

    // ---- add host manually ----
    fun addHost(ip: String, mac: String?, name: String?) {
        if (!NetUtils.validateIp(ip)) { log("ERROR: invalid IP address."); return }
        val e = env ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedMac = when {
                !mac.isNullOrBlank() -> {
                    if (!NetUtils.validateMac(mac)) { log("ERROR: invalid MAC."); return@launch }
                    mac.lowercase()
                }
                else -> NetEnvResolver.resolveMac(binaryPath, e.interfaceName, e.localIp, e.localMac, ip)
                    ?: run { log("ERROR: could not resolve MAC. Specify it manually."); return@launch }
            }
            val host = Host(ip, resolvedMac, name)
            withContext(Dispatchers.Main) {
                if (hosts.contains(host)) { log("ERROR: host already exists.") }
                else { hosts.add(host); log("OK: host added.") }
            }
        }
    }

    // ---- bandwidth monitor (for the Monitor screen) ----
    fun startMonitoring(targets: List<Host>): List<Host> {
        val sp = spoofer ?: return emptyList()
        val mon = monitor ?: return emptyList()
        val added = mutableListOf<Host>()
        targets.forEach { h ->
            if (!h.spoofed) { sp.add(h); added.add(h) }
            mon.add(h)
        }
        return added // caller frees these when leaving the screen
    }

    fun monitorResult(host: Host): BandwidthMonitor.Result? = monitor?.get(host)

    fun stopMonitoring(temporarilyAdded: List<Host>) {
        viewModelScope.launch(Dispatchers.IO) { temporarilyAdded.forEach { freeHostBlocking(it) } }
    }

    // ---- analyze ----
    fun analyze(targets: List<Host>, durationSec: Int, onResult: (List<AnalyzeRow>) -> Unit) {
        val sp = spoofer ?: return
        val mon = monitor ?: return
        viewModelScope.launch {
            val toFree = mutableListOf<Host>()
            val prev = HashMap<Host, Pair<Long, Long>>()
            withContext(Dispatchers.IO) {
                targets.forEach { h ->
                    if (!h.spoofed) toFree.add(h)
                    sp.add(h); mon.add(h)
                    val r = mon.get(h)
                    prev[h] = (r?.uploadTotalSize?.value ?: 0L) to (r?.downloadTotalSize?.value ?: 0L)
                }
            }
            log("OK: analyzing traffic for ${durationSec}s.")
            delay(durationSec * 1000L)
            val rows = targets.map { h ->
                val r = mon.get(h)
                val up = (r?.uploadTotalSize?.value ?: 0L) - (prev[h]?.first ?: 0L)
                val down = (r?.downloadTotalSize?.value ?: 0L) - (prev[h]?.second ?: 0L)
                AnalyzeRow(hosts.indexOf(h), h.ip, h.name ?: "", up, down)
            }
            log("OK: cleaning up analysis.")
            withContext(Dispatchers.IO) { toFree.forEach { freeHostBlocking(it) } }
            onResult(rows)
        }
    }

    // ---- watch ----
    val watchlist: Set<Host> get() = watcher?.hosts?.toSet() ?: emptySet()
    val watchLog: List<HostWatcher.LogEntry> get() = watcher?.log?.toList() ?: emptyList()
    var watchTick by mutableStateOf(0); private set
    val watchInterval: Int get() = watcher?.interval ?: 45
    val watchIntensity: Int get() = watcher?.intensity ?: ScanIntensity.NORMAL
    val watchRange: List<String>? get() = watcher?.range

    fun watchAdd(targets: List<Host>) { targets.forEach { watcher?.add(it) }; watchTick++ }
    fun watchRemove(targets: List<Host>) { targets.forEach { watcher?.remove(it) }; watchTick++ }

    fun watchSet(attribute: String, value: String) {
        val w = watcher ?: return
        when (attribute.lowercase()) {
            "range", "iprange", "ip_range" -> {
                val r = NetUtils.parseRange(value)
                if (r != null) w.range = r else log("ERROR: invalid IP range.")
            }
            "interval" -> value.toIntOrNull()?.let { w.interval = it } ?: log("ERROR: invalid interval.")
            "intensity", "scan_intensity" -> w.intensity = value.toIntOrNull()?.takeIf { it in 1..3 } ?: ScanIntensity.NORMAL
            else -> log("ERROR: '$attribute' is an invalid setting.")
        }
        watchTick++
    }

    private fun startWatchLoop() {
        watchJob?.cancel()
        watchJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                val w = watcher ?: break
                delay(w.interval * 1000L)
                val reconnects = runCatching { w.scanForReconnects() }.getOrDefault(emptyMap())
                for ((old, new) in reconnects) reconnectCallback(old, new)
            }
        }
    }

    private suspend fun reconnectCallback(old: Host, new: Host) {
        withContext(Dispatchers.Main) {
            val idx = hosts.indexOf(old)
            if (idx < 0) return@withContext
            hosts[idx] = new
        }
        spoofer?.remove(old, restore = false)
        spoofer?.add(new)
        watcher?.remove(old); watcher?.add(new)
        limiter?.replace(old, new)
        monitor?.replace(old, new)
        watcher?.log?.add(
            HostWatcher.LogEntry(old.mac, old.ip, new.ip, timeFmt.format(Date()))
        )
        watchTick++
        log("WATCH: ${old.ip} reconnected as ${new.ip}")
    }

    // ---- JSON export / import (base64, mirrors manager.py) ----
    fun exportJson(file: File): Boolean = try {
        val obj = JSONObject()
        hosts.forEach { h ->
            obj.put(h.ip, JSONObject().put("mac", h.mac).put("hostname", h.name ?: ""))
        }
        val encoded = Base64.encodeToString(obj.toString().toByteArray(), Base64.NO_WRAP)
        file.writeText(encoded)
        log("OK: exported ${hosts.size} hosts to ${file.name}.")
        true
    } catch (e: Exception) {
        log("ERROR: export failed: ${e.message}")
        false
    }

    fun importJson(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val decoded = String(Base64.decode(file.readText().trim(), Base64.NO_WRAP))
                val obj = JSONObject(decoded)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val ip = keys.next()
                    val sub = obj.getJSONObject(ip)
                    addHost(ip, sub.optString("mac").ifEmptyNull(), sub.optString("hostname").ifEmptyNull())
                }
                log("OK: imported hosts from ${file.name}.")
            } catch (e: Exception) {
                log("ERROR: import failed: ${e.message}")
            }
        }
    }

    // ---- shutdown (mirrors interrupt) ----
    fun shutdown() {
        val e = env
        viewModelScope.launch(Dispatchers.IO) {
            spoofer?.stop()
            monitor?.stop()
            hosts.toList().forEach { freeHostBlocking(it) }
            if (e != null) Engine.stop(e.interfaceName)
        }
        watchJob?.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        shutdown()
    }

    private fun direction(upload: Boolean, download: Boolean): Int {
        var d = Direction.NONE
        if (upload) d = d or Direction.OUTGOING
        if (download) d = d or Direction.INCOMING
        return if (d == Direction.NONE) Direction.BOTH else d
    }

    private fun String.ifEmptyNull(): String? = if (this.isBlank()) null else this
}

data class AnalyzeRow(val id: Int, val ip: String, val name: String, val uploadBytes: Long, val downloadBytes: Long)
