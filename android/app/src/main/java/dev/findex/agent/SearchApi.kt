package dev.findex.agent

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/** One Result of `GET /api/v1/search`. */
data class Hit(
    val device: String,
    val parentPath: String,
    val name: String,
    val folder: Boolean,
    val size: Long?,
    val modifiedNs: Long?,
    val online: Boolean,
) {
    val path: String get() = if (parentPath.endsWith("/") || parentPath.endsWith("\\")) parentPath + name else "$parentPath/$name"
}

data class Page(val total: Long, val hits: List<Hit>)

/** The token was refused (revoked, or the Server was reset): log in again. */
class Unauthorized : IOException("not logged in")

/** The Server's HTTP API, at the address the Agent enrolled with. */
object SearchApi {
    private const val TIMEOUT_MS = 15_000

    /** `wss://host:port/api/v1/sync` → `https://host:port`. */
    fun baseUrl(context: Context): String? {
        val raw = File(Agent.stateDir(context), "server.url").takeIf { it.exists() }?.readText()?.trim() ?: return null
        val u = URI(raw)
        val scheme = if (u.scheme == "ws") "http" else "https"
        val port = if (u.port == -1) "" else ":${u.port}"
        return "$scheme://${u.host}$port"
    }

    private fun open(url: String): HttpURLConnection =
        (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
        }

    /** Trades user name and password for an API Token named after this device. */
    fun issueToken(base: String, user: String, password: String, name: String): String {
        val c = open("$base/api/v1/tokens")
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("user", user).put("password", password).put("name", name)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return when (c.responseCode) {
                201 -> JSONObject(c.inputStream.bufferedReader().readText()).getString("token")
                401 -> throw IOException("Wrong user name or password")
                else -> throw IOException("Server answered HTTP ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }

    fun search(base: String, token: String, query: String, offset: Int, count: Int): Page {
        val q = URLEncoder.encode(query, "UTF-8")
        val c = open("$base/api/v1/search?q=$q&offset=$offset&count=$count")
        try {
            c.setRequestProperty("Authorization", "Bearer $token")
            when (c.responseCode) {
                200 -> {}
                401 -> throw Unauthorized()
                else -> throw IOException("Search failed: HTTP ${c.responseCode}")
            }
            val json = JSONObject(c.inputStream.bufferedReader().readText())
            val arr = json.getJSONArray("results")
            val hits = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Hit(
                    device = o.optString("device"),
                    parentPath = o.optString("parent_path"),
                    name = o.optString("name"),
                    folder = o.optBoolean("folder"),
                    size = if (o.isNull("size")) null else o.optLong("size"),
                    modifiedNs = if (o.isNull("date_modified_ns")) null else o.optLong("date_modified_ns"),
                    online = o.optString("availability") == "online",
                )
            }
            return Page(json.optLong("total"), hits)
        } finally {
            c.disconnect()
        }
    }
}
