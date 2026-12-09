package dev.findex.agent

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import uniffi.findex_android.AgentException
import uniffi.findex_android.syncOnce
import uniffi.findex_android.syncPiped
import java.io.IOException
import kotlin.concurrent.thread

/** The scan helper failed or couldn't be started. */
class HelperException(message: String) : Exception(message)

/** Syncs one [Target] at one [Level]. Blocks its thread: call on an IO dispatcher. */
object Runner {
    suspend fun sync(context: Context, level: Level, t: Target, active: Boolean): ULong {
        val state = Agent.stateDir(context).path
        if (level == Level.NORMAL) return syncOnce(state, t.root, active, t.excludes)
        val argv = buildList {
            add(context.applicationInfo.nativeLibraryDir + "/libfindex_scan.so")
            add(t.root)
            if (active) add("--active")
            t.excludes.forEach { add("--exclude"); add(it) }
        }
        return if (level == Level.ROOT) {
            val run = HelperRun(listOf("su", "-c", "exec " + argv.joinToString(" ") { HelperRun.shellQuote(it) }))
            piped(state, t, active, run.output) { run.error() }
        } else {
            val service = Access.scanService(context)
            val out = try {
                service.scan(argv.toTypedArray())
            } catch (e: RemoteException) {
                throw HelperException("the Shizuku scan service failed: $e")
            }
            piped(state, t, active, relay(out)) { service.lastError() }
        }
    }

    /**
     * Copies [remote] into a pipe made in this process. The Agent reopens its input through
     * `/proc/self/fd/<n>`, which the kernel refuses (EACCES) for a pipe made by another user: the
     * Shizuku service runs as the shell user.
     */
    private fun relay(remote: ParcelFileDescriptor): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createPipe()
        thread(name = "scan-relay") {
            try {
                ParcelFileDescriptor.AutoCloseInputStream(remote).use { input ->
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use { input.copyTo(it) }
                }
            } catch (e: IOException) {
                Log.w(TAG, "scan relay stopped: ${e.message}") // the Agent or the service went away
            }
        }
        return read
    }

    private fun piped(state: String, t: Target, active: Boolean, out: ParcelFileDescriptor, error: () -> String): ULong =
        out.use {
            try {
                syncPiped(state, t.root, active, "/proc/self/fd/${it.fd}")
            } catch (e: AgentException.Failed) {
                // "stopped early" from the Agent is explained by the helper's own error.
                Log.w(TAG, "sync of ${t.root} failed: ${e.detail}")
                val why = try {
                    error()
                } catch (r: RemoteException) {
                    "the Shizuku scan service died: $r"
                }
                if (why.isNotEmpty()) throw HelperException("${e.detail} (helper: $why)")
                throw e
            }
        }

    private const val TAG = "findex"
}
