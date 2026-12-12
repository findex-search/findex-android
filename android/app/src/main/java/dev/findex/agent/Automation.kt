package dev.findex.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.content.edit
import androidx.work.WorkManager
import uniffi.findex_android.stopSync

/**
 * Control from automation apps (Tasker, MacroDroid, Automate, `adb shell am broadcast`), as
 * plain intents and as a Tasker/Locale plugin action. Off until switched on in Settings, since
 * any app on the phone can send these.
 *
 * Intents (broadcast to `dev.findex.agent`, or with `-n dev.findex.agent/.AutomationReceiver`):
 * - `dev.findex.agent.action.SYNC_NOW`: start a full-speed sync.
 * - `dev.findex.agent.action.STOP_SYNC`: stop the running sync (it resumes later).
 * - `dev.findex.agent.action.SEARCH` with extra `query`: as an activity intent (`am start`,
 *   Tasker "Send Intent", target Activity) opens Search with that query; as a broadcast or plugin
 *   action it posts a notification that opens it, since Android doesn't let apps open windows
 *   from the background.
 *
 * After every sync the app broadcasts `dev.findex.agent.event.SYNC_FINISHED` with extras `ok`
 * (boolean) and `text` (the status line), for automation apps that listen to intents.
 */
object Automation {
    const val SYNC_NOW = "dev.findex.agent.action.SYNC_NOW"
    const val STOP_SYNC = "dev.findex.agent.action.STOP_SYNC"
    const val SEARCH = "dev.findex.agent.action.SEARCH"
    const val SYNC_FINISHED = "dev.findex.agent.event.SYNC_FINISHED"
    const val EXTRA_QUERY = "query"

    // Tasker/Locale plugin protocol (public API, no library needed).
    const val FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val KEY_ACTION = "findex.action"

    private const val TAG = "findex"
    private const val PREFS = "automation"

    fun enabled(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)

    fun setEnabled(c: Context, on: Boolean) =
        if (Demo.on) Unit else c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("enabled", on) }

    /** Marks the app's own intents (its notification), which other apps can't forge. */
    const val EXTRA_TOKEN = "dev.findex.agent.extra.TOKEN"

    /** A random secret of this installation, made on first use. */
    fun ownToken(c: Context): String {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.getString("token", null)?.let { return it }
        val bytes = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val t = bytes.joinToString("") { "%02x".format(it) }
        p.edit { putString("token", t) }
        return t
    }

    /** Runs one action; returns why it didn't, or null. */
    fun run(c: Context, action: String, query: String?): String? {
        if (!enabled(c)) return "automation is off (findex → Settings → Automation)"
        when (action) {
            SYNC_NOW -> {
                if (!Agent.enrolled(c)) return "not enrolled"
                SyncWorker.syncNow(c)
            }
            STOP_SYNC -> {
                WorkManager.getInstance(c).cancelUniqueWork(SyncWorker.NOW)
                stopSync()
            }
            // A broadcast can't open a window from the background (Android 10+): offer it as a
            // notification. Started as an activity intent, MainActivity takes the query directly.
            SEARCH -> Notices.search(c, query.orEmpty())
            else -> return "unknown action $action"
        }
        Log.i(TAG, "automation: $action")
        return null
    }

    /** Tells listening automation apps a sync ended. */
    fun finished(c: Context, ok: Boolean, text: String) {
        if (!enabled(c)) return
        c.sendBroadcast(Intent(SYNC_FINISHED).putExtra("ok", ok).putExtra("text", text))
    }

    /** The plugin's saved settings: which action, and the query for SEARCH. */
    fun bundle(action: String, query: String) = Bundle().apply {
        putString(KEY_ACTION, action)
        putString(EXTRA_QUERY, query)
    }

    fun blurb(action: String, query: String) = when (action) {
        SYNC_NOW -> "Sync now"
        STOP_SYNC -> "Stop sync"
        else -> "Search: $query"
    }
}

/** Receives the plain intents and the Tasker plugin's FIRE_SETTING. */
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val (action, query) = if (intent.action == Automation.FIRE_SETTING) {
            val b = intent.getBundleExtra(Automation.EXTRA_BUNDLE) ?: return
            (b.getString(Automation.KEY_ACTION) ?: return) to b.getString(Automation.EXTRA_QUERY)
        } else {
            (intent.action ?: return) to intent.getStringExtra(Automation.EXTRA_QUERY)
        }
        Automation.run(ctx, action, query)?.let { Log.w("findex", "automation refused: $it") }
    }
}
