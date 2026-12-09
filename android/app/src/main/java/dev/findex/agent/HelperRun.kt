package dev.findex.agent

import android.os.ParcelFileDescriptor
import java.io.IOException
import kotlin.concurrent.thread

/**
 * One run of the scan helper (`libfindex_scan.so`): its stdout arrives on [output], which the
 * Agent reads through `/proc/self/fd/<n>`. Used in the app (root, through `su`) and in the
 * Shizuku user service (shell user).
 */
class HelperRun(argv: List<String>) {
    private val process = ProcessBuilder(argv).start()

    @Volatile
    private var stderr = ""

    val output: ParcelFileDescriptor

    init {
        val (read, write) = ParcelFileDescriptor.createPipe()
        output = read
        thread(name = "scan-out") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { process.inputStream.copyTo(it) }
            } catch (_: IOException) {
                process.destroy() // the reader went away
            }
        }
        thread(name = "scan-err") {
            // Destroying the helper closes the stream under us; that must not kill this process.
            stderr = try {
                process.errorStream.bufferedReader().readText().take(MAX_ERR)
            } catch (e: IOException) {
                "stderr unreadable: ${e.message}"
            }
        }
    }

    /** "" after the helper succeeded, else its exit code and stderr. Waits briefly for it to exit. */
    fun error(): String {
        if (!process.waitFor(EXIT_WAIT_S, java.util.concurrent.TimeUnit.SECONDS)) return ""
        val code = process.exitValue()
        return if (code == 0) "" else "scan helper exited with $code: ${stderr.trim()}"
    }

    companion object {
        private const val MAX_ERR = 4_000
        private const val EXIT_WAIT_S = 3L

        /** Quotes [s] for `sh -c`. */
        fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
    }
}
