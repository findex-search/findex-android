package dev.findex.agent

import android.content.Context
import android.os.Environment
import java.io.File

/** Where the Agent keeps its Device Credential and the folder it indexes. */
object Agent {
    fun stateDir(context: Context): File = File(context.filesDir, "agent").apply { mkdirs() }

    fun enrolled(context: Context): Boolean = File(stateDir(context), "server.url").exists()

    /** Shared storage ("Internal storage" in the Files app). */
    fun root(): String = Environment.getExternalStorageDirectory().absolutePath

    fun canReadAll(): Boolean = Environment.isExternalStorageManager()
}
