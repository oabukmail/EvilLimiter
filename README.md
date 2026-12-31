# Evil Limiter (Android)

A rooted-Android port of [**evillimiter-ng**](https://github.com/KevinCrrl/evillimiter-ng) — a tool to
**monitor, analyze, limit and block the bandwidth** (upload/download) of devices on your local
network, without physical or administrative access to those devices.

Like the original, it works by combining [**ARP spoofing**](https://en.wikipedia.org/wiki/ARP_spoofing)
(to place your phone in the middle of a victim device's traffic) with
[**traffic shaping / filtering**](https://en.wikipedia.org/wiki/Traffic_shaping) (to throttle or drop
that traffic). It is built in **Kotlin + Jetpack Compose (Material 3)** with a small native engine for
the raw-packet work.

> ⚠️ **Requires a rooted device.** Intercepting or limiting *other* devices on the network needs raw
> socket (`CAP_NET_RAW`) and firewall access, which Android only grants to `root`. On a non-rooted
> device the app cannot function.

---

## Features (parity with evillimiter-ng)

| Capability | Description |
| ---------- | ----------- |
| **Scan** | Discover online hosts via ARP sweep. Quick / Normal / Intense intensities and a custom IP range (`192.168.1.1-192.168.1.50` or `/24`). |
| **Limit** | Throttle a host's bandwidth to a rate (`200kbit`, `1mbit`, `2gbit`), upload / download / both. |
| **Block** | Drop a host's forwarded traffic entirely, upload / download / both. |
| **Free** | Remove all restrictions and restore the host's ARP tables. |
| **Add host** | Manually add a host by IP (MAC auto-resolved or specified). |
| **Monitor** | Live per-host upload/download rate, totals, and packet counts. |
| **Analyze** | Measure a host's traffic over a fixed duration and compare with bars. |
| **Watch** | Re-scan periodically and automatically re-apply limits when a watched host reconnects with a new IP. |
| **Export / Import** | Save & restore scanned hosts as a base64-encoded JSON file. |

---

## Requirements

- A **rooted** Android device (Magisk / KernelSU / etc.) with a working `su`.
- `iptables` available via root (present on virtually all Android kernels) — used for blocking and packet marking.
- `tc` with **HTB** support available via root — used for bandwidth *rate limiting*. Many stock kernels
  lack `tc`; **blocking still works without it**, and the app warns in the log if rate limiting is unavailable.
- Android 14 (API 34) or newer. Built against `compileSdk`/`targetSdk` 37.

> **IPv4 only.** ARP spoofing relies on ARP, which exists only in IPv4 networks.

---

## How to use

1. **Build & install** (see below) and launch the app.
2. On the **Setup** screen, approve the superuser (`su`) prompt. The root-status card turns green; if it
   doesn't, tap the **↻ retry** button after granting.
3. The **Detected configuration** card auto-resolves your interface, local IP/MAC, gateway IP/MAC and
   netmask. Use **Manual override (advanced)** only if you need to pin a value.
4. Tap **Initialize engine**.
5. On the **Hosts** tab, tap **Scan** to discover devices. Select one or more hosts, then **Limit**,
   **Block**, or **Free** them.
6. Use the **Monitor**, **Analyze** and **Watch** tabs for live usage, traffic analysis, and reconnect
   auto-re-limiting. The **Log** tab shows engine activity and warnings.

---

## Building

```bash
# Debug APK
./gradlew :app:assembleDebug

# Install to a connected device
./gradlew :app:installDebug
```

The build compiles the native engine via CMake/NDK for `arm64-v8a`, `armeabi-v7a` and `x86_64`.

---

## How it works (architecture)

The Linux original used `scapy` for packets and `nftables` + `tc` for shaping. Those don't exist on
Android, so the functionality is split across a native helper and the root shell:

```
┌─────────────────────────────────────────────────────────────┐
│ Jetpack Compose UI  (ui/EvilLimiterApp.kt, ui/Screens.kt)     │
│   Setup · Hosts · Monitor · Analyze · Watch · Log             │
└───────────────┬───────────────────────────────────────────────┘
                │
        EvilLimiterViewModel  (the "CoreLimiter")
                │
   ┌────────────┼───────────────┬───────────────┬──────────────┐
   │            │               │               │              │
 Scanner     ArpSpoofer     Bandwidth        Limiter       HostWatcher
   │            │            Monitor            │              │
   └──── native engine (su) ─┘            iptables + tc (su)   rescan loop
         libellcore.so
```

- **Native ARP engine** — [`app/src/main/cpp/main.c`](app/src/main/cpp/main.c), built by CMake as
  `libellcore.so`. It opens raw `AF_PACKET` sockets to do ARP **scan**, **resolve**, **spoof**
  (continuous man-in-the-middle poisoning) and IP **sniff** (bandwidth accounting). Because raw sockets
  need `CAP_NET_RAW`, it runs as a **root helper process launched via `su`**. The `.so` naming plus
  `android:extractNativeLibs="true"` makes the APK extract it to a real, executable path.
- **Blocking & rate limiting** — [`core/Limiter.kt`](app/src/main/java/com/bigos/evillimitter/core/Limiter.kt)
  runs `iptables` (DROP for blocking, `MARK` for shaping) and `tc` HTB classes via `su`, mirroring the
  original's nftables/tc logic.
- **Environment resolution** — [`core/NetEnvResolver.kt`](app/src/main/java/com/bigos/evillimitter/core/NetEnvResolver.kt)
  uses `ConnectivityManager`/`DhcpInfo` for addresses, reads the local MAC from sysfs via root, and
  resolves the gateway MAC with a native ARP request.

### Source map vs. evillimiter-ng

| evillimiter-ng (Python) | This project (Kotlin / C) |
| ----------------------- | ------------------------- |
| `networking/scan.py` | `HostScanner` + native `scan` |
| `networking/spoof.py` | `ArpSpoofer` + native `spoof` |
| `networking/monitor.py` | `BandwidthMonitor` + native `sniff` |
| `networking/limit.py` | `Limiter.kt` (iptables + tc) |
| `networking/watch.py` | `HostWatcher` |
| `networking/utils.py` | `BitRate`, `ByteValue`, `NetUtils` in `Model.kt` |
| `lib/manager.py` (`CoreLimiter`) | `EvilLimiterViewModel.kt` |
| `lib/envnet.py` | `NetEnvResolver.kt` + `Engine` in `Limiter.kt` |
| `menus/main_menu.py` (CLI) | Compose UI (`ui/`) |

---

## Legal & ethical use

This tool is for **authorized** use only: your own network, or one you have explicit written permission
to test. ARP spoofing and traffic interception against networks or devices you do not own or control
may be **illegal** in your jurisdiction. You are solely responsible for how you use it. The authors
accept no liability for misuse.

See the upstream project's [LEGAL.md](https://github.com/KevinCrrl/evillimiter-ng/blob/main/LEGAL.md).

---

## Credits & license

Behaviour and design are a port of **evillimiter-ng** by KevinCrrl and contributors, licensed
**GPL-2.0-only**. This Android port follows the same license.

See the bundled [LICENSE](LICENSE) for the full GPL-2.0-only text.
