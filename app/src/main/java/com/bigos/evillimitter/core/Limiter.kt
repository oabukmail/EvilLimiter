/*
 * Traffic shaping / blocking, ported from networking/limit.py and the
 * lib/envnet.py + networking/utils.py setup helpers.
 *
 * Linux evillimiter-ng used nftables + tc. On Android we use iptables (legacy,
 * near-universally present) for marking & blocking, plus tc HTB for the actual
 * rate limiting, all executed through root (`su`).
 */
package com.bigos.evillimitter.core

/** Sets up / tears down IP forwarding and the tc root qdisc. */
object Engine {

    fun initialize(iface: String): Boolean {
        val cmds = listOf(
            // enable IPv4 forwarding (sysctl may be absent; write proc directly)
            "echo 1 > /proc/sys/net/ipv4/ip_forward",
            // fresh tc root htb qdisc for rate limiting
            "tc qdisc del dev $iface root 2>/dev/null",
            "tc qdisc add dev $iface root handle 1:0 htb",
        )
        // forwarding is the critical part; tc may fail on kernels without HTB.
        RootShell.execAll(cmds)
        val fwd = RootShell.exec("cat /proc/sys/net/ipv4/ip_forward").stdout.trim()
        return fwd == "1"
    }

    fun stop(iface: String) {
        RootShell.execAll(
            listOf(
                "tc qdisc del dev $iface root 2>/dev/null",
                "iptables -t mangle -F POSTROUTING 2>/dev/null",
                "iptables -t mangle -F PREROUTING 2>/dev/null",
                "echo 0 > /proc/sys/net/ipv4/ip_forward",
            )
        )
    }
}

class Limiter(private val iface: String) {

    private class Record(
        val uploadId: Int,
        val downloadId: Int,
        val rate: BitRate?,      // null => blocked
        val direction: Int,
        val rules: MutableList<String> = mutableListOf(), // iptables delete specs
    )

    private val records = LinkedHashMap<Host, Record>()
    private var idSeq = 1
    private val lock = Any()

    private fun newIds(): Pair<Int, Int> = synchronized(lock) {
        val a = idSeq++
        val b = idSeq++
        a to b
    }

    fun block(host: Host, direction: Int) {
        synchronized(lock) {
            removeInternal(host, Direction.BOTH)
            val (up, down) = newIds()
            val rec = Record(up, down, null, direction)
            val cmds = mutableListOf<String>()
            if (direction and Direction.OUTGOING == Direction.OUTGOING) {
                cmds += "iptables -I FORWARD -s ${host.ip} -j DROP"
                rec.rules += "FORWARD -s ${host.ip} -j DROP"
            }
            if (direction and Direction.INCOMING == Direction.INCOMING) {
                cmds += "iptables -I FORWARD -d ${host.ip} -j DROP"
                rec.rules += "FORWARD -d ${host.ip} -j DROP"
            }
            RootShell.execAll(cmds)
            records[host] = rec
            host.blocked = true
        }
    }

    fun limit(host: Host, direction: Int, rate: BitRate) {
        synchronized(lock) {
            removeInternal(host, Direction.BOTH)
            val (up, down) = newIds()
            val rec = Record(up, down, rate, direction)
            val cmds = mutableListOf<String>()
            val rateStr = rate.toString()
            if (direction and Direction.OUTGOING == Direction.OUTGOING) {
                cmds += "tc class add dev $iface parent 1:0 classid 1:$up htb rate $rateStr burst $rateStr"
                cmds += "tc filter add dev $iface parent 1:0 protocol all prio $up handle $up fw flowid 1:$up"
                cmds += "iptables -t mangle -A POSTROUTING -s ${host.ip} -j MARK --set-mark $up"
                rec.rules += "mangle POSTROUTING -s ${host.ip} -j MARK --set-mark $up"
            }
            if (direction and Direction.INCOMING == Direction.INCOMING) {
                cmds += "tc class add dev $iface parent 1:0 classid 1:$down htb rate $rateStr burst $rateStr"
                cmds += "tc filter add dev $iface parent 1:0 protocol all prio $down handle $down fw flowid 1:$down"
                cmds += "iptables -t mangle -A PREROUTING -d ${host.ip} -j MARK --set-mark $down"
                rec.rules += "mangle PREROUTING -d ${host.ip} -j MARK --set-mark $down"
            }
            RootShell.execAll(cmds)
            records[host] = rec
            host.limited = true
        }
    }

    fun unlimit(host: Host, direction: Int) {
        synchronized(lock) { removeInternal(host, direction) }
    }

    private fun removeInternal(host: Host, direction: Int) {
        val rec = records[host] ?: return
        val cmds = mutableListOf<String>()
        if (direction and Direction.OUTGOING == Direction.OUTGOING) {
            cmds += tcDelete(rec.uploadId)
        }
        if (direction and Direction.INCOMING == Direction.INCOMING) {
            cmds += tcDelete(rec.downloadId)
        }
        // delete all tracked iptables rules (-D mirrors the add spec)
        for (spec in rec.rules) {
            cmds += when {
                spec.startsWith("mangle ") -> "iptables -t mangle -D ${spec.removePrefix("mangle ")}"
                else -> "iptables -D $spec"
            }
        }
        RootShell.execAll(cmds)
        records.remove(host)
        host.limited = false
        host.blocked = false
    }

    fun replace(old: Host, new: Host) {
        synchronized(lock) {
            val info = records[old] ?: return
            val rate = info.rate
            val dir = info.direction
            removeInternal(old, Direction.BOTH)
            if (rate == null) block(new, dir) else limit(new, dir, rate)
        }
    }

    private fun tcDelete(id: Int): List<String> = listOf(
        "tc filter del dev $iface parent 1:0 prio $id 2>/dev/null",
        "tc class del dev $iface parent 1:0 classid 1:$id 2>/dev/null",
    )

    /** Human-readable status string for the hosts table. */
    fun prettyStatus(host: Host): String {
        synchronized(lock) {
            val rec = records[host] ?: return "Free"
            val rate = rec.rate
            val parts = mutableListOf<String>()
            if (rec.direction == Direction.BOTH || rec.direction == Direction.OUTGOING) {
                parts += "${if (rate == null) "0bit" else rate.toString()}\u2191"
            }
            if (rec.direction == Direction.BOTH || rec.direction == Direction.INCOMING) {
                parts += "${if (rate == null) "0bit" else rate.toString()}\u2193"
            }
            return parts.joinToString(" ").trim()
        }
    }
}
