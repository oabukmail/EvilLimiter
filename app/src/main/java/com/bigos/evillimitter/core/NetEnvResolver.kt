/*
 * Resolves the network environment (interface, local & gateway addresses,
 * netmask). On Linux evillimiter-ng used psutil/scapy; on Android we combine
 * the framework APIs with root (sysfs for the local MAC, ARP for the gateway
 * MAC).  Mirrors lib/envnet.py process_arguments().
 */
package com.bigos.evillimitter.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface

sealed class EnvResult {
    data class Ok(val env: NetEnv) : EnvResult()
    data class Err(val message: String) : EnvResult()
}

object NetEnvResolver {

    /**
     * Resolve the environment. [overrides] lets the user pin any field from
     * the setup screen (mirrors the -i/-g/-m/-n CLI flags).
     */
    fun resolve(
        context: Context,
        binaryPath: String,
        ifaceOverride: String? = null,
        gatewayIpOverride: String? = null,
        gatewayMacOverride: String? = null,
        netmaskOverride: String? = null,
    ): EnvResult {
        // --- local IPv4 + netmask (ConnectivityManager first, then DhcpInfo) ---
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        var localIp: String? = null
        var prefixLen: Int? = null

        val active = cm.activeNetwork
        if (active != null) {
            val lp = cm.getLinkProperties(active)
            val v4: LinkAddress? = lp?.linkAddresses?.firstOrNull { it.address is Inet4Address }
            if (v4 != null) {
                localIp = v4.address.hostAddress
                prefixLen = v4.prefixLength
            }
        }

        @Suppress("DEPRECATION")
        val dhcp = (context.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.dhcpInfo

        if (localIp == null && dhcp != null && dhcp.ipAddress != 0) {
            localIp = intToIp(dhcp.ipAddress)
        }
        if (localIp == null) return EnvResult.Err("No active IPv4 connection. Connect to Wi-Fi first.")

        // netmask
        val netmask = netmaskOverride ?: when {
            prefixLen != null -> bitsToNetmask(prefixLen)
            dhcp != null && dhcp.netmask != 0 -> intToIp(dhcp.netmask)
            else -> "255.255.255.0"
        }

        // --- interface name ---
        val iface = ifaceOverride ?: interfaceForIp(localIp) ?: "wlan0"

        // --- gateway IP ---
        val gatewayIp = gatewayIpOverride ?: when {
            dhcp != null && dhcp.gateway != 0 -> intToIp(dhcp.gateway)
            else -> deriveGateway(localIp, netmask)
        } ?: return EnvResult.Err("Gateway IP could not be resolved; specify it manually.")

        // --- local MAC (needs root to read sysfs on modern Android) ---
        val localMac = readLocalMac(iface)
            ?: return EnvResult.Err("Could not read the MAC of $iface (root required).")

        // --- gateway MAC via native ARP resolve (root) ---
        val gatewayMac = gatewayMacOverride?.lowercase() ?: resolveMac(binaryPath, iface, localIp, localMac, gatewayIp)
            ?: return EnvResult.Err("Gateway MAC for $gatewayIp could not be resolved.")

        if (!NetUtils.validateMac(gatewayMac)) return EnvResult.Err("Gateway MAC is invalid.")

        return EnvResult.Ok(
            NetEnv(
                interfaceName = iface,
                localIp = localIp,
                localMac = localMac,
                gatewayIp = gatewayIp,
                gatewayMac = gatewayMac,
                netmask = netmask,
            )
        )
    }

    /** Resolve a single host's MAC by IP using the native engine (root). */
    fun resolveMac(
        binaryPath: String,
        iface: String,
        localIp: String,
        localMac: String,
        targetIp: String,
        timeoutMs: Int = 3000,
    ): String? {
        val result = StringBuilder()
        val lock = Object()
        val proc = NativeProcess.launch(
            binaryPath,
            listOf("resolve", iface, localIp, localMac, timeoutMs.toString(), targetIp),
            onLine = { line ->
                synchronized(lock) { if (result.isEmpty()) result.append(line.trim()); lock.notifyAll() }
            },
            onExit = { synchronized(lock) { lock.notifyAll() } },
        ) ?: return null
        synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs + 1000
            while (result.isEmpty() && proc.alive && System.currentTimeMillis() < deadline) {
                lock.wait(500)
            }
        }
        proc.stop()
        val mac = result.toString().trim()
        return if (NetUtils.validateMac(mac)) mac.lowercase() else null
    }

    private fun readLocalMac(iface: String): String? {
        // Try framework first (may be hidden), then root sysfs.
        runCatching {
            val ni = NetworkInterface.getByName(iface)
            val hw = ni?.hardwareAddress
            if (hw != null && hw.size == 6 && hw.any { it.toInt() != 0 }) {
                return hw.joinToString(":") { "%02x".format(it) }
            }
        }
        val r = RootShell.exec("cat /sys/class/net/$iface/address")
        val mac = r.stdout.trim()
        return if (NetUtils.validateMac(mac)) mac.lowercase() else null
    }

    private fun interfaceForIp(ip: String): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().firstOrNull { ni ->
            ni.inetAddresses.toList().any { it.hostAddress == ip }
        }?.name
    }.getOrNull()

    private fun deriveGateway(ip: String, netmask: String): String? = runCatching {
        // Common convention: network address + 1.
        val ipl = ipToLong(ip)
        val mask = ipToLong(netmask)
        val network = ipl and mask
        longToIp(network + 1)
    }.getOrNull()

    private fun intToIp(v: Int): String {
        // DhcpInfo stores addresses little-endian.
        return "${v and 0xff}.${(v shr 8) and 0xff}.${(v shr 16) and 0xff}.${(v shr 24) and 0xff}"
    }

    private fun bitsToNetmask(bits: Int): String {
        val mask = if (bits == 0) 0L else (-1L shl (32 - bits)) and 0xffffffffL
        return longToIp(mask)
    }

    private fun ipToLong(ip: String): Long {
        val p = ip.split(".").map { it.toLong() }
        return (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
    }

    private fun longToIp(v: Long): String =
        "${(v shr 24) and 0xff}.${(v shr 16) and 0xff}.${(v shr 8) and 0xff}.${v and 0xff}"
}
