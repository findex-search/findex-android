package dev.findex.agent

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.findex_android.AgentException
import uniffi.findex_android.checkIn
import java.util.concurrent.TimeUnit

/**
 * Every 15 minutes (Android's shortest period; Doze may stretch it) a short connection tells the
 * Server this device is reachable, so other devices see it as "standby" rather than offline.
 * No scan, no data: one TLS handshake, bundled by Android with other apps' jobs.
 */
class CheckInWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        // A sync or the on-screen connection already shows it online (and holds the one slot).
        if (!Agent.enrolled(ctx) || SyncWorker.isRunning() || Presence.connected()) return Result.success()
        return withContext(Dispatchers.IO) {
            try {
                checkIn(Agent.stateDir(ctx).path, Wake.endpoint(ctx))
            } catch (e: AgentException) {
                Log.w("findex", "check-in failed: ${e.message}")
            }
            Result.success()
        }
    }

    companion object {
        private const val NAME = "check-in"
        private const val PREFS = "checkin"

        fun enabled(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", true)

        fun setEnabled(c: Context, on: Boolean) {
            if (Demo.on) return
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("enabled", on) }
            schedule(c)
        }

        /** A check-in right away (a new push endpoint to report). */
        fun now(c: Context) {
            val req = androidx.work.OneTimeWorkRequestBuilder<CheckInWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueueUniqueWork("check-in-now", androidx.work.ExistingWorkPolicy.REPLACE, req)
        }

        fun schedule(c: Context) {
            if (Demo.on) return
            val wm = WorkManager.getInstance(c)
            if (!enabled(c) || !Agent.enrolled(c)) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<CheckInWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
