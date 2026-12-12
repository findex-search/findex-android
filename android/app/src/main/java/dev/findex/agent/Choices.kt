package dev.findex.agent

import android.content.Context
import android.os.storage.StorageManager
import androidx.core.content.edit

/** One folder tree a sync run sends: an Index Root and the subtrees it leaves out. */
data class Target(val root: String, val label: String, val excludes: List<String>)

/** The user's choices: which access level to use and what to sync. */
object Choices {
    private const val PREFS = "choices"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun level(context: Context): Level =
        prefs(context).getString("level", null)?.let { runCatching { Level.valueOf(it) }.getOrNull() } ?: Level.NORMAL

    fun setLevel(context: Context, level: Level) = if (Demo.on) Unit else prefs(context).edit { putString("level", level.name) }

    fun rootOk(context: Context) = prefs(context).getBoolean("rootOk", false)

    fun setRootOk(context: Context, ok: Boolean) = if (Demo.on) Unit else prefs(context).edit { putBoolean("rootOk", ok) }

    fun enabled(context: Context, key: String, default: Boolean = true) = prefs(context).getBoolean("on:$key", default)

    fun setEnabled(context: Context, key: String, on: Boolean) = if (Demo.on) Unit else prefs(context).edit { putBoolean("on:$key", on) }

    /** Storage volumes (internal, SD cards, USB drives) as (path, label). */
    fun volumes(context: Context): List<Pair<String, String>> = if (Demo.on) Demo.volumes else
        context.getSystemService(StorageManager::class.java).storageVolumes
            .filter { it.state == android.os.Environment.MEDIA_MOUNTED }
            .mapNotNull { v -> v.directory?.let { it.absolutePath to v.getDescription(context) } }

    /** Hours between background syncs. */
    fun intervalHours(context: Context): Int = prefs(context).getInt("intervalHours", 6)

    fun setIntervalHours(context: Context, hours: Int) = if (Demo.on) Unit else prefs(context).edit { putInt("intervalHours", hours) }

    const val APP_FOLDERS = "appFolders"
    const val DATA = "/data"

    /** What a sync run at [level] sends. */
    fun targets(context: Context, level: Level): List<Target> {
        val appFolders = level >= Level.SHELL && enabled(context, APP_FOLDERS)
        val out = volumes(context).filter { enabled(context, it.first) }.map { (path, label) ->
            Target(path, label, if (appFolders) emptyList() else listOf("$path/Android/data", "$path/Android/obb"))
        }.toMutableList()
        // /data/media is the storage behind the internal volume: already indexed above.
        if (level == Level.ROOT && enabled(context, DATA, default = false)) {
            out += Target(DATA, "Data partition", listOf("/data/media"))
        }
        return out
    }
}
