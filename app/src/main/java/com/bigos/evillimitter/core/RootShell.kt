/*
 * Root access helpers. Everything evillimiter-ng did as root on Linux
 * (packet injection, nftables/tc) maps here to a `su` process on a rooted
 * Android device.
 */
package com.bigos.evillimitter.core

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String) {
    val ok: Boolean get() = exitCode == 0
}

/** One-shot root command execution via `su -c`. */
object RootShell {

    @Volatile
    private var cachedRoot: Boolean? = null

    /**
     * Detect root. Only a positive result is cached, so a device that grants
     * the su prompt a moment after the first check is picked up on retry.
     * Several invocation styles are tried because su implementations differ
     * (Magisk, KernelSU, legacy SuperSU) in how they accept a command.
     */
    fun isRootAvailable(): Boolean {
        if (cachedRoot == true) return true

        // Strategy 1: pipe the command through su's stdin (most compatible;
        // this is also the form that reliably blocks on the grant dialog).
        if (checkViaStdin()) { cachedRoot = true; return true }
        // Strategy 2: classic `su -c "id -u"`.
        if (checkViaDashC()) { cachedRoot = true; return true }

        cachedRoot = false
        return false
    }

    private fun isRoot(output: String): Boolean {
        val t = output.trim()
        return t.lineSequence().any { it.trim() == "0" } || t.contains("uid=0")
    }

    private fun checkViaStdin(): Boolean = runCatching {
        val p = ProcessBuilder("su").redirectErrorStream(true).start()
        OutputStreamWriter(p.outputStream).use { w ->
            w.write("id -u\n")
            w.write("exit\n")
            w.flush()
        }
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        isRoot(out)
    }.getOrDefault(false)

    private fun checkViaDashC(): Boolean = runCatching {
        val p = ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        isRoot(out)
    }.getOrDefault(false)

    /** Run a single command as root and capture its output. */
    fun exec(command: String): ShellResult = try {
        val p = ProcessBuilder("su", "-c", command).start()
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        val code = p.waitFor()
        ShellResult(code, out, err)
    } catch (e: Exception) {
        ShellResult(-1, "", e.message ?: "failed to run su")
    }

    /** Run several commands in one root shell; returns false if any failed. */
    fun execAll(commands: List<String>): Boolean {
        if (commands.isEmpty()) return true
        val script = commands.joinToString("\n")
        return try {
            val p = ProcessBuilder("su").redirectErrorStream(true).start()
            OutputStreamWriter(p.outputStream).use { w ->
                w.write(script)
                w.write("\nexit\n")
                w.flush()
            }
            p.inputStream.bufferedReader().readText()
            p.waitFor() == 0
        } catch (e: Exception) {
            false
        }
    }
}

/**
 * A long-lived root helper process running the bundled native ARP engine
 * (libellcore.so). Stdout is delivered line-by-line to [onLine]; commands are
 * written to stdin via [send].
 */
class NativeProcess private constructor(
    private val process: Process,
    private val writer: OutputStreamWriter,
) {
    @Volatile
    var alive: Boolean = true
        private set

    private var readerThread: Thread? = null

    fun send(line: String) {
        if (!alive) return
        runCatching {
            synchronized(writer) {
                writer.write(line)
                writer.write("\n")
                writer.flush()
            }
        }
    }

    fun stop() {
        alive = false
        runCatching { send("quit") }
        runCatching { process.destroy() }
    }

    fun waitFor(): Int = runCatching { process.waitFor() }.getOrDefault(-1)

    private fun startReader(onLine: (String) -> Unit, onExit: () -> Unit) {
        readerThread = Thread {
            try {
                val br = BufferedReader(InputStreamReader(process.inputStream))
                while (true) {
                    val line = br.readLine() ?: break
                    if (line.isNotEmpty()) onLine(line)
                }
            } catch (_: Exception) {
            } finally {
                alive = false
                onExit()
            }
        }.apply { isDaemon = true; start() }
    }

    companion object {
        /**
         * Launch `ellcore <args>` as root. [binaryPath] is the extracted
         * libellcore.so path (applicationInfo.nativeLibraryDir/libellcore.so).
         */
        fun launch(
            binaryPath: String,
            args: List<String>,
            onLine: (String) -> Unit = {},
            onExit: () -> Unit = {},
        ): NativeProcess? = try {
            // `su -c <cmd>`: build a single shell string with quoted args.
            val cmd = buildString {
                append(shellQuote(binaryPath))
                for (a in args) {
                    append(' ')
                    append(shellQuote(a))
                }
            }
            val p = ProcessBuilder("su", "-c", cmd).start()
            val np = NativeProcess(p, OutputStreamWriter(p.outputStream))
            np.startReader(onLine, onExit)
            np
        } catch (e: Exception) {
            null
        }

        private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

        /** Resolve the extracted native helper path for this app. */
        fun binaryPath(nativeLibDir: String): String =
            File(nativeLibDir, "libellcore.so").absolutePath
    }
}
