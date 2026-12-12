package dev.findex.agent

import android.content.Context
import androidx.core.content.edit
import java.text.DateFormat
import java.util.Date

/** The last sync result, shown on the main screen. */
object Status {
    private const val PREFS = "status"

    fun save(context: Context, text: String, ok: Boolean) {
        if (Demo.on) return
        val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("text", "$stamp: $text")
            putBoolean("ok", ok)
        }
    }

    fun text(context: Context): String = if (Demo.on) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(System.currentTimeMillis() - 1_800_000)) + ": " + Demo.STATUS
    } else {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("text", null) ?: "Not synced yet"
    }

    /** False when the last run failed (shown as an error). */
    fun ok(context: Context): Boolean = Demo.on || context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("ok", true)
}
