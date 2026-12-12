package dev.findex.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.findex_android.AgentException
import uniffi.findex_android.stopSync
import java.util.concurrent.TimeUnit

/**
 * One sync run. Periodic runs use Quiet Mode (paced, battery not low); "sync now" runs in
 * Active Mode as a dataSync foreground job. Between runs the phone is offline for the Server.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        // Demo mode pretends to be enrolled: never sync on its behalf.
        if (Demo.on) return Result.success()
        if (!Agent.enrolled(ctx) || !Agent.canReadAll()) return Result.failure()
        // One sync at a time: the Server keeps a single live Session per Device, so two runs
        // (a periodic one and "Sync now") would reset each other's connection.
        if (!running.compareAndSet(false, true)) {
            Log.i(TAG, "another sync is already running; skipping this one")
            return Result.success()
        }
        // The Server keeps one connection per Device: the sync takes over from presence.
        Presence.pause()
        try {
            return runSync(ctx)
        } finally {
            running.set(false)
            Presence.resume(ctx)
        }
    }

    private suspend fun runSync(ctx: Context): Result {
        val active = inputData.getBoolean(KEY_ACTIVE, false)
        Log.i(TAG, "sync run starts (${if (active) "Sync now" else "background"})")
        // Started from the background (automation apps, a broadcast), Android 12+ refuses a foreground
        // service; the run then goes on as plain (expedited) work instead of failing.
        if (active) {
            try {
                setForeground(foregroundInfo())
            } catch (e: IllegalStateException) {
                Log.w(TAG, "sync runs without its notification: ${e.message}")
            }
        }
        val level = Choices.level(ctx)
        // A missing level skips its targets instead of syncing them with less: a Reconcile with
        // fewer rights would delete what the higher level found.
        if (Access.state(ctx, level) != Access.State.READY) {
            failure("${level.label} access isn't available; nothing synced", active)
            return again(active)
        }
        var total = 0L
        val failed = mutableListOf<String>()
        val targets = Choices.targets(ctx, level)
        for ((i, t) in targets.withIndex()) {
            // Background runs follow the battery rules before every target; "Sync now" doesn't.
            when (val v = if (active) BatteryPolicy.Verdict.Go else BatteryPolicy.check(ctx, running = i > 0)) {
                BatteryPolicy.Verdict.Go -> {}
                is BatteryPolicy.Verdict.Wait -> {
                    Status.save(ctx, "Background sync waiting: ${v.reason}", ok = true)
                    BatteryPolicy.setOwed(ctx, true)
                    return waitCharging(v.ms)
                }
                is BatteryPolicy.Verdict.Stop -> return paused(v.reason)
            }
            // Set by the watch below when the rules end this target's sync early.
            var stopped: String? = null
            setProgress(workDataOf(KEY_LABEL to t.label, KEY_STEP to i + 1, KEY_STEPS to targets.size))
            try {
                total += coroutineScope {
                    val watch = if (active) null else launch { stopped = watchBattery(ctx) }
                    try {
                        withContext(Dispatchers.IO) { Runner.sync(ctx, level, t, active) }.toLong()
                    } finally {
                        watch?.cancel()
                    }
                }
            } catch (e: AgentException.Refused) {
                failure("Refused by the server: ${e.detail}. Enroll again.", active)
                return Result.failure()
            } catch (e: AgentException.Failed) {
                stopped?.let { return paused(it) }
                failed += "${t.label}: ${e.detail}"
            } catch (e: HelperException) {
                stopped?.let { return paused(it) }
                failed += "${t.label}: ${e.message}"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Anything else (binder, timeout) must still end up in the status line.
                Log.e(TAG, "sync of ${t.root} failed", e)
                failed += "${t.label}: $e"
            }
        }
        if (!active) BatteryPolicy.setOwed(ctx, false)
        return if (failed.isEmpty()) {
            Log.i(TAG, "sync run done: $total entries")
            Status.save(ctx, "Synced $total entries (${level.label})", ok = true)
            Automation.finished(ctx, ok = true, text = "Synced $total entries")
            if (!active) Notices.clearError(ctx)
            Result.success()
        } else {
            Log.w(TAG, "sync run failed: $total entries; $failed")
            failure("Synced $total entries; failed:\n${failed.joinToString("\n")}", active)
            again(active)
        }
    }

    /** Records a failed run; a background run also notifies, as nobody is looking at the app. */
    private fun failure(text: String, active: Boolean) {
        Status.save(applicationContext, text, ok = false)
        Automation.finished(applicationContext, ok = false, text = text)
        if (!active) Notices.error(applicationContext, text)
    }

    /** The battery rules put this background run off; with "only while charging", plugging in starts the next. */
    private fun paused(reason: String): Result {
        val ctx = applicationContext
        Log.i(TAG, "background sync paused: $reason")
        Status.save(ctx, "Background sync paused: $reason", ok = true)
        BatteryPolicy.setOwed(ctx, true)
        if (BatteryPolicy.settings(ctx).onlyCharging) whenCharging(ctx)
        return Result.success()
    }

    /**
     * Charging, but not for long enough yet: stays here for the rest of the wait and hears the
     * charger being pulled, which ends the wait (plugging in again starts it from zero). A job may
     * only run for a few minutes, so a long wait continues in a follow-up job.
     */
    private suspend fun waitCharging(ms: Long): Result {
        val ctx = applicationContext
        val pulled = withTimeoutOrNull(minOf(ms, WAIT_CHUNK_MS)) { BatteryPolicy.awaitUnplug(ctx) } != null
        if (pulled) {
            BatteryPolicy.unplugged(ctx)
            return paused("unplugged before the wait was over")
        }
        later(ctx, 0) // checks again: goes on waiting, or syncs with a fresh time budget
        return Result.success()
    }

    /**
     * Watches the battery rules while one target syncs and ends that sync when they say stop
     * (unplugged for longer than the grace time, or below the minimum level). Returns the reason.
     */
    private suspend fun watchBattery(ctx: Context): String {
        while (true) {
            // Wakes at once when the charger is pulled, so the grace time counts from that moment.
            withTimeoutOrNull(WATCH_MS) { BatteryPolicy.awaitUnplug(ctx) }
            val v = BatteryPolicy.check(ctx, running = true)
            if (v is BatteryPolicy.Verdict.Stop) {
                stopSync()
                return v.reason
            }
        }
    }

    /**
     * Background runs retry with backoff. "Sync now" ends instead: a run waiting for its retry
     * would keep the button busy and swallow the next tap.
     */
    private fun again(active: Boolean): Result = if (active) Result.failure() else Result.retry()

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()

    private fun foregroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Sync", NotificationManager.IMPORTANCE_LOW),
        )
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("findex is syncing")
            .setOngoing(true)
            .build()
        return ForegroundInfo(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private const val KEY_ACTIVE = "active"
        private const val TAG = "findex"
        private val running = java.util.concurrent.atomic.AtomicBoolean(false)

        /** The short foreground notice an expedited wake-up connection may need on older Androids. */
        fun quietForeground(c: Context): ForegroundInfo {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sync", NotificationManager.IMPORTANCE_LOW))
            val n = NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("findex is sending a file")
                .setSilent(true)
                .build()
            return ForegroundInfo(5, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }

        /** A sync run is going on in this process. */
        fun isRunning() = running.get()
        const val KEY_LABEL = "label"
        const val KEY_STEP = "step"
        const val KEY_STEPS = "steps"
        private const val CHANNEL = "sync"
        private const val WATCH_MS = 15_000L
        private const val WAIT_CHUNK_MS = 8 * 60_000L
        const val PERIODIC = "periodic-sync"
        const val NOW = "sync-now"
        const val NOW_TAG = "now"

        /** Quiet Mode sync every [Choices.intervalHours]; the battery rules are checked in the run. */
        fun schedule(context: Context, replace: Boolean = false) {
            if (Demo.on) return
            val req = PeriodicWorkRequestBuilder<SyncWorker>(Choices.intervalHours(context).toLong(), TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(
                    PERIODIC,
                    if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                    req,
                )
        }

        private const val LATER = "sync-later"

        /** One background attempt after [ms] (the charging delay). */
        private fun later(context: Context, ms: Long) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInitialDelay(ms, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(LATER, ExistingWorkPolicy.REPLACE, req)
        }

        /** One background attempt as soon as the device charges (it then waits the plug delay). */
        private fun whenCharging(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresCharging(true)
                        .build(),
                )
                .build()
            // REPLACE: the run that asks may be the previous such attempt itself, which KEEP would keep.
            WorkManager.getInstance(context).enqueueUniqueWork(LATER, ExistingWorkPolicy.REPLACE, req)
        }

        fun syncNow(context: Context) {
            if (Demo.on) return
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(workDataOf(KEY_ACTIVE to true))
                .addTag(NOW_TAG)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
