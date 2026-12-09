package dev.findex.agent

import android.content.Context
import android.util.Log
import uniffi.findex_android.AgentException
import uniffi.findex_android.goOffline
import uniffi.findex_android.stayOnline
import kotlin.concurrent.thread

/**
 * Keeps this device online on the Server while the app is on screen. The Server allows one
 * connection per Device, so a sync run pauses presence ([pause]) and hands it back ([resume]).
 */
object Presence {
    @Volatile
    private var visible = false

    @Volatile
    private var paused = false

    @Volatile
    private var running: Thread? = null

    /** Drops and reopens the connection (to report a new push endpoint). */
    fun reconnect(context: Context) {
        stop()
        if (visible) start(context.applicationContext)
    }

    /** The on-screen connection is open. */
    fun connected() = running?.isAlive == true

    /** The app came on screen. */
    fun shown(context: Context) {
        visible = true
        start(context.applicationContext)
    }

    /** The app left the screen. */
    fun hidden() {
        visible = false
        stop()
    }

    /** A sync starts: give it the connection. */
    fun pause() {
        paused = true
        stop()
    }

    /** The sync ended: back online if the app is still on screen. */
    fun resume(context: Context) {
        paused = false
        if (visible) start(context.applicationContext)
    }

    @Synchronized
    private fun start(ctx: Context) {
        if (paused || running?.isAlive == true || !Agent.enrolled(ctx)) return
        running = thread(name = "findex-online") {
            try {
                stayOnline(Agent.stateDir(ctx).path, WakeWorker.SERVE_ROOT, Wake.serveFiles(ctx), Wake.endpoint(ctx))
            } catch (e: AgentException) {
                Log.w("findex", "online connection ended: ${e.message}")
            }
        }
    }

    private fun stop() {
        goOffline()
        running?.join(2_000)
        running = null
    }
}
