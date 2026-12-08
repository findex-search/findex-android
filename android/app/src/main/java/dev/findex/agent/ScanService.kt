package dev.findex.agent

import android.os.ParcelFileDescriptor
import kotlin.system.exitProcess

/** The Shizuku user service: runs as the shell user and starts the scan helper on request. */
class ScanService : IScanService.Stub() {
    @Volatile
    private var last: HelperRun? = null

    override fun scan(argv: Array<String>): ParcelFileDescriptor = HelperRun(argv.toList()).also { last = it }.output

    override fun lastError(): String = last?.error() ?: ""

    override fun destroy() {
        exitProcess(0)
    }
}
