package dev.findex.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * When background syncs may run. Both rules can be on; then both must allow it.
 * - Only while charging: a sync starts only after the device has been charging for [plugDelayMin]
 *   minutes, and a running sync stops only after it has been unplugged for [unplugGraceMin]
 *   minutes, so quick replugging or switching power banks doesn't start or stop syncs.
 * - Minimum level: below [minLevel] syncs stop, and they resume only at minLevel + [resumeMargin],
 *   so a level hovering around the minimum doesn't start and stop syncs over and over.
 * "Sync now" ignores both.
 */
object BatteryPolicy {
    private const val PREFS = "battery"
    private const val MINUTE_MS = 60_000L

    data class Settings(
        val onlyCharging: Boolean,
        val plugDelayMin: Int,
        val unplugGraceMin: Int,
        val minEnabled: Boolean,
        val minLevel: Int,
        val resumeMargin: Int,
    )

    data class Battery(val level: Int, val charging: Boolean)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun settings(c: Context) = prefs(c).let {
        Settings(
            onlyCharging = it.getBoolean("onlyCharging", false),
            plugDelayMin = it.getInt("plugDelayMin", 10),
            unplugGraceMin = it.getInt("unplugGraceMin", 5),
            minEnabled = it.getBoolean("minEnabled", true),
            minLevel = it.getInt("minLevel", 20),
            resumeMargin = it.getInt("resumeMargin", 5),
        )
    }

    fun save(c: Context, s: Settings) = if (Demo.on) Unit else prefs(c).edit {
        putBoolean("onlyCharging", s.onlyCharging)
        putInt("plugDelayMin", s.plugDelayMin)
        putInt("unplugGraceMin", s.unplugGraceMin)
        putBoolean("minEnabled", s.minEnabled)
        putInt("minLevel", s.minLevel)
        putInt("resumeMargin", s.resumeMargin)
    }

    fun battery(c: Context): Battery? {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return Battery(level * 100 / scale, plugged)
    }

    /** Remembered between checks: since when charging / unplugged (ms), and the low-battery latch. */
    data class Memory(val chargingSince: Long?, val unpluggedSince: Long?, val belowMin: Boolean)

    /** The answer of [decide]. */
    sealed interface Verdict {
        data object Go : Verdict

        /** Ask again after [ms] (charging, but not for long enough yet). */
        data class Wait(val ms: Long, val reason: String) : Verdict

        data class Stop(val reason: String) : Verdict
    }

    /**
     * Whether a background sync may start ([running] = false) or go on ([running] = true) at [now].
     * Pure: returns the updated memory too.
     */
    fun decide(s: Settings, b: Battery, m: Memory, now: Long, running: Boolean): Pair<Verdict, Memory> {
        var mem = m
        var verdict: Verdict = Verdict.Go
        if (s.minEnabled) {
            val resumeAt = s.minLevel + s.resumeMargin
            val below = if (mem.belowMin) b.level < resumeAt else b.level < s.minLevel
            mem = mem.copy(belowMin = below)
            if (below) verdict = Verdict.Stop("battery ${b.level} % (resumes at $resumeAt %)")
        }
        if (b.charging) {
            mem = mem.copy(chargingSince = mem.chargingSince ?: now, unpluggedSince = null)
        } else {
            mem = mem.copy(chargingSince = null, unpluggedSince = mem.unpluggedSince ?: now)
        }
        if (s.onlyCharging && verdict == Verdict.Go) {
            verdict = if (b.charging) {
                val left = s.plugDelayMin * MINUTE_MS - (now - (mem.chargingSince ?: now))
                if (left > 0 && !running) Verdict.Wait(left, "charging for less than ${s.plugDelayMin} min") else Verdict.Go
            } else {
                val unplugged = now - (mem.unpluggedSince ?: now)
                if (running && unplugged < s.unplugGraceMin * MINUTE_MS) Verdict.Go else Verdict.Stop("not charging")
            }
        }
        return verdict to mem
    }

    /** Records the moment the charger was pulled, so a later plug-in starts its wait from zero. */
    fun unplugged(c: Context, now: Long = System.currentTimeMillis()) = prefs(c).edit {
        putLong("chargingSince", -1)
        putLong("unpluggedSince", now)
    }

    /**
     * Returns when the charger is pulled. Android sends this event only to running apps, so it is
     * used while a background sync waits or runs; a start on plugging in comes from WorkManager's
     * charging constraint instead.
     */
    suspend fun awaitUnplug(c: Context) = suspendCancellableCoroutine { cont ->
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                context.unregisterReceiver(this)
                if (cont.isActive) cont.resume(Unit)
            }
        }
        val filter = IntentFilter(Intent.ACTION_POWER_DISCONNECTED)
        ContextCompat.registerReceiver(c, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        cont.invokeOnCancellation {
            try {
                c.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
                // The event arrived just before: already unregistered.
            }
        }
    }

    /** A background sync was put off by these rules and should run once they allow it. */
    fun owed(c: Context): Boolean = prefs(c).getBoolean("owed", false)

    fun setOwed(c: Context, owed: Boolean) = prefs(c).edit { putBoolean("owed", owed) }

    /** Checks the live battery against the settings and records the new memory. */
    fun check(c: Context, running: Boolean): Verdict {
        val b = battery(c) ?: return Verdict.Go
        val p = prefs(c)
        val m = Memory(
            chargingSince = p.getLong("chargingSince", -1).takeIf { it >= 0 },
            unpluggedSince = p.getLong("unpluggedSince", -1).takeIf { it >= 0 },
            belowMin = p.getBoolean("belowMin", false),
        )
        val (verdict, next) = decide(settings(c), b, m, System.currentTimeMillis(), running)
        p.edit {
            putLong("chargingSince", next.chargingSince ?: -1)
            putLong("unpluggedSince", next.unpluggedSince ?: -1)
            putBoolean("belowMin", next.belowMin)
        }
        return verdict
    }
}
