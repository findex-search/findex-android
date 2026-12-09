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
import kotlinx.coroutines.withContext
import uniffi.findex_android.AgentException
import java.util.concurrent.TimeUnit

/**
 * One sync run. Periodic runs use Quiet Mode (paced, battery not low); "sync now" runs in
 * Active Mode as a dataSync foreground job. Between runs the phone is offline for the Server.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!Agent.enrolled(ctx) || !Agent.canReadAll()) return Result.failure()
        val active = inputData.getBoolean(KEY_ACTIVE, false)
        Log.i(TAG, "sync run starts (${if (active) "Sync now" else "background"})")
        if (active) setForeground(foregroundInfo())
        val level = Choices.level(ctx)
        // A missing level skips its targets instead of syncing them with less: a Reconcile with
        // fewer rights would delete what the higher level found.
        if (Access.state(ctx, level) != Access.State.READY) {
            Status.save(ctx, "${level.label} access isn't available; nothing synced", ok = false)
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
                    later(ctx, v.ms)
                    return Result.success()
                }
                is BatteryPolicy.Verdict.Stop -> {
                    Status.save(ctx, "Background sync paused: ${v.reason}", ok = true)
                    // With "only while charging", plugging in starts the next attempt.
                    if (BatteryPolicy.settings(ctx).onlyCharging) whenCharging(ctx)
                    return Result.success()
                }
            }
            setProgress(workDataOf(KEY_LABEL to t.label, KEY_STEP to i + 1, KEY_STEPS to targets.size))
            try {
                total += withContext(Dispatchers.IO) { Runner.sync(ctx, level, t, active) }.toLong()
            } catch (e: AgentException.Refused) {
                Status.save(ctx, "Refused by the server: ${e.detail}. Enroll again.", ok = false)
                return Result.failure()
            } catch (e: AgentException.Failed) {
                failed += "${t.label}: ${e.detail}"
            } catch (e: HelperException) {
                failed += "${t.label}: ${e.message}"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Anything else (binder, timeout) must still end up in the status line.
                Log.e(TAG, "sync of ${t.root} failed", e)
                failed += "${t.label}: $e"
            }
        }
        return if (failed.isEmpty()) {
            Log.i(TAG, "sync run done: $total entries")
            Status.save(ctx, "Synced $total entries (${level.label})", ok = true)
            Result.success()
        } else {
            Log.w(TAG, "sync run failed: $total entries; $failed")
            Status.save(ctx, "Synced $total entries; failed:\n${failed.joinToString("\n")}", ok = false)
            again(active)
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
        const val KEY_LABEL = "label"
        const val KEY_STEP = "step"
        const val KEY_STEPS = "steps"
        private const val CHANNEL = "sync"
        const val PERIODIC = "periodic-sync"
        const val NOW = "sync-now"
        const val NOW_TAG = "now"

        /** Quiet Mode sync every [Choices.intervalHours]; the battery rules are checked in the run. */
        fun schedule(context: Context, replace: Boolean = false) {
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
            WorkManager.getInstance(context).enqueueUniqueWork(LATER, ExistingWorkPolicy.KEEP, req)
        }

        fun syncNow(context: Context) {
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
