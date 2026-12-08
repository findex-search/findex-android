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
        thread(name = "scan-err") { stderr = process.errorStream.bufferedReader().readText().take(MAX_ERR) }
    }

    /** "" while the helper runs or after it succeeded, else its exit code and stderr. */
    fun error(): String {
        if (process.isAlive) return ""
        val code = process.exitValue()
        return if (code == 0) "" else "scan helper exited with $code: ${stderr.trim()}"
    }

    companion object {
        private const val MAX_ERR = 4_000

        /** Quotes [s] for `sh -c`. */
        fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
    }
}
