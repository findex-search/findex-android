package dev.findex.agent

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** How much of the filesystem the app can read. Each level reaches everything below it. */
enum class Level(val label: String, val reach: String) {
    NORMAL("Normal", "Shared storage, SD cards and USB drives"),
    SHELL("ADB (Shizuku)", "Also other apps' folders: Android/data and Android/obb"),
    ROOT("Root", "Also the data partition: app data, system settings"),
}

/** What each level needs and whether it's there right now. */
object Access {
    enum class State { READY, NEEDS_GRANT, UNAVAILABLE }

    fun state(context: Context, level: Level): State = when (level) {
        Level.NORMAL -> if (Agent.canReadAll()) State.READY else State.NEEDS_GRANT
        Level.SHELL -> shizuku()
        Level.ROOT -> if (Choices.rootOk(context)) State.READY else State.NEEDS_GRANT
    }

    private fun shizuku(): State = when {
        !Shizuku.pingBinder() -> State.UNAVAILABLE
        Shizuku.isPreV11() -> State.UNAVAILABLE
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> State.READY
        else -> State.NEEDS_GRANT
    }

    fun requestShizuku() = Shizuku.requestPermission(SHIZUKU_REQUEST)

    /** Asks `su` (the root manager may prompt) and remembers the answer. Blocks: call off the UI thread. */
    fun checkRoot(context: Context): Boolean {
        val ok = try {
            val p = ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start()
            val done = p.waitFor(ROOT_TIMEOUT_S, TimeUnit.SECONDS)
            done && p.exitValue() == 0 && p.inputStream.bufferedReader().readText().trim() == "0"
        } catch (_: java.io.IOException) {
            false // no su binary
        }
        Choices.setRootOk(context, ok)
        return ok
    }

    private var service: IScanService? = null

    /** The scan service in the Shizuku user service, bound on first use. */
    suspend fun scanService(context: Context): IScanService = service ?: withTimeout(BIND_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    val s = IScanService.Stub.asInterface(binder)
                    service = s
                    if (cont.isActive) cont.resume(s)
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    service = null
                }
            }
            val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ScanService::class.java.name))
                .daemon(false)
                .processNameSuffix("scan")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)
            Shizuku.bindUserService(args, conn)
        }
    }

    private const val SHIZUKU_REQUEST = 1
    private const val ROOT_TIMEOUT_S = 30L
    private const val BIND_TIMEOUT_MS = 15_000L
}
