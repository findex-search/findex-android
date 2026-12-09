package dev.findex.agent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.edit

/**
 * When background syncs may run. Both rules can be on; then both must allow it.
 * - Only while charging: after unplugging, a sync may go on until the battery has dropped
 *   [hysteresis] points below the level it was unplugged at.
 * - Minimum level: below [minLevel] syncs stop, and they resume only at minLevel + hysteresis,
 *   so a level hovering around the minimum doesn't start and stop syncs over and over.
 * "Sync now" ignores both.
 */
object BatteryPolicy {
    private const val PREFS = "battery"

    data class Settings(val onlyCharging: Boolean, val minEnabled: Boolean, val minLevel: Int, val hysteresis: Int)

    data class Battery(val level: Int, val charging: Boolean)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun settings(c: Context) = prefs(c).let {
        Settings(
            onlyCharging = it.getBoolean("onlyCharging", false),
            minEnabled = it.getBoolean("minEnabled", true),
            minLevel = it.getInt("minLevel", 20),
            hysteresis = it.getInt("hysteresis", 5),
        )
    }

    fun save(c: Context, s: Settings) = prefs(c).edit {
        putBoolean("onlyCharging", s.onlyCharging)
        putBoolean("minEnabled", s.minEnabled)
        putInt("minLevel", s.minLevel)
        putInt("hysteresis", s.hysteresis)
    }

    fun battery(c: Context): Battery? {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return Battery(level * 100 / scale, plugged)
    }

    /** Remembered between checks: the level when last seen charging, and the low-battery latch. */
    data class Memory(val lastChargingLevel: Int?, val belowMin: Boolean)

    /** Why a background sync may not run now (null = it may), and the updated memory. Pure. */
    fun decide(s: Settings, b: Battery, m: Memory): Pair<String?, Memory> {
        var mem = m
        val reasons = mutableListOf<String>()
        if (s.onlyCharging) {
            if (b.charging) {
                mem = mem.copy(lastChargingLevel = b.level)
            } else {
                val unpluggedAt = mem.lastChargingLevel
                if (unpluggedAt == null || b.level < unpluggedAt - s.hysteresis) {
                    reasons += "not charging"
                }
            }
        }
        if (s.minEnabled) {
            val resumeAt = s.minLevel + s.hysteresis
            val below = if (mem.belowMin) b.level < resumeAt else b.level < s.minLevel
            mem = mem.copy(belowMin = below)
            if (below) reasons += "battery ${b.level} % (resumes at ${if (m.belowMin || b.level < s.minLevel) resumeAt else s.minLevel} %)"
        }
        return (if (reasons.isEmpty()) null else reasons.joinToString(", ")) to mem
    }

    /** Checks the live battery against the settings and records the new memory. */
    fun blockReason(c: Context): String? {
        val b = battery(c) ?: return null
        val p = prefs(c)
        val m = Memory(
            lastChargingLevel = p.getInt("lastChargingLevel", -1).takeIf { it >= 0 },
            belowMin = p.getBoolean("belowMin", false),
        )
        val (reason, next) = decide(settings(c), b, m)
        p.edit {
            putInt("lastChargingLevel", next.lastChargingLevel ?: -1)
            putBoolean("belowMin", next.belowMin)
        }
        return reason
    }
}
