package dev.findex.agent

import android.content.Context
import android.os.Environment
import java.io.File

/** Where the Agent keeps its Device Credential, and whether it may read shared storage. */
object Agent {
    fun stateDir(context: Context): File = File(context.filesDir, "agent").apply { mkdirs() }

    fun enrolled(context: Context): Boolean = Demo.on || File(stateDir(context), "server.url").exists()

    fun canReadAll(): Boolean = Environment.isExternalStorageManager()
}
