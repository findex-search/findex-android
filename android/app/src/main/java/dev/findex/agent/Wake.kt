package dev.findex.agent

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import uniffi.findex_android.AgentException
import uniffi.findex_android.goOffline
import uniffi.findex_android.stayOnline
import kotlin.concurrent.thread

/**
 * Waking on demand: the app registers with a UnifiedPush distributor (e.g. the ntfy app) and
 * tells the Server its endpoint at every check-in. When another device wants a file or thumbnail
 * from this phone while it's in standby, the Server pushes "wake" and [WakeWorker] connects for
 * a couple of minutes to serve it.
 */
object Wake {
    private const val PREFS = "wake"
    const val INSTANCE = "default"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(c: Context) = prefs(c).getBoolean("enabled", true)

    fun setEnabled(c: Context, on: Boolean) {
        if (Demo.on) return
        prefs(c).edit { putBoolean("enabled", on) }
        if (on) (c as? android.app.Activity)?.let { register(it) } else {
            UnifiedPush.unregister(c, INSTANCE)
            setEndpoint(c, "")
        }
    }

    /** "Let my other devices open files from this phone" (Transfers and thumbnails). */
    fun serveFiles(c: Context) = prefs(c).getBoolean("serveFiles", false)

    /** Where other Devices may open Files: only the storage volumes this phone syncs. */
    fun serveRoots(c: Context): List<String> =
        Choices.targets(c, Choices.level(c)).map { it.root }.filter { it != Choices.DATA }

    fun setServeFiles(c: Context, on: Boolean) = if (Demo.on) Unit else prefs(c).edit { putBoolean("serveFiles", on) }

    /** The endpoint to report at the next check-in ("" = forget it on the Server). */
    fun endpoint(c: Context): String? = prefs(c).getString("endpoint", null)

    fun setEndpoint(c: Context, url: String) {
        prefs(c).edit { putString("endpoint", url) }
        // Connected (app open): reconnect so that connection reports it; else a quick check-in.
        if (Presence.connected()) Presence.reconnect(c) else CheckInWorker.now(c)
    }

    /** The distributor in use, or null. */
    fun distributor(c: Context): String? = UnifiedPush.getAckDistributor(c)

    /** Registers with the current or default distributor (asks the user when there are several). */
    fun register(activity: android.app.Activity) {
        if (Demo.on) return
        if (!enabled(activity) || !Agent.enrolled(activity)) return
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { ok ->
            if (ok) UnifiedPush.register(activity, INSTANCE, "findex", null)
        }
    }
}

/** Receives endpoint changes and wake-up pushes from the distributor. */
class FindexPushService : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        Log.i("findex", "push endpoint registered")
        Wake.setEndpoint(applicationContext, endpoint.url)
    }

    override fun onMessage(message: PushMessage, instance: String) {
        Log.i("findex", "wake-up push received")
        WakeWorker.start(applicationContext)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        Log.w("findex", "push registration failed: $reason")
    }

    override fun onUnregistered(instance: String) {
        Wake.setEndpoint(applicationContext, "")
    }
}

/** Connects for [ONLINE_MS] after a wake-up push, serving Files if allowed, then disconnects. */
class WakeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        // Already connected (app on screen, or a sync): nothing to do.
        if (!Agent.enrolled(ctx) || Presence.connected() || SyncWorker.isRunning()) return Result.success()
        val t = thread(name = "findex-wake") {
            try {
                stayOnline(Agent.stateDir(ctx).path, Wake.serveRoots(ctx), Wake.serveFiles(ctx), Wake.endpoint(ctx))
            } catch (e: AgentException) {
                Log.w("findex", "wake connection ended: ${e.message}")
            }
        }
        delay(ONLINE_MS)
        if (!Presence.connected()) goOffline()
        withContext(Dispatchers.IO) { t.join(3_000) }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = SyncWorker.quietForeground(applicationContext)

    companion object {
        private const val NAME = "wake"
        private const val ONLINE_MS = 2 * 60_000L

        fun start(c: Context) {
            val req = OneTimeWorkRequestBuilder<WakeWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, req)
        }
    }
}
