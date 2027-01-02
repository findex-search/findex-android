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
    /** `[device, volume, local]`, for content and thumbnail requests. */
    val id: List<Long> = emptyList(),
    /** The parent path in volume GUID form (`\\?\Volume{GUID}\folder`), when the Volume has one. */
    val volumeParentPath: String? = null,
) {
    /** The full path in volume GUID form (`\\?\Volume{GUID}\folder\file`), when the Volume has one. */
    val volumeGuidPath: String? get() = volumeParentPath?.let { if (it.endsWith("\\")) it + name else "$it\\$name" }
    val isImage: Boolean get() = !folder && name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS

    val path: String get() = if (parentPath.endsWith("/") || parentPath.endsWith("\\")) parentPath + name else "$parentPath/$name"
}

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "tif", "tiff", "ico", "heic", "heif")

data class Page(
    val total: Long,
    val hits: List<Hit>,
    /** Summed size of the matching Files, and the Entries searched (as the Web UI's status bar). */
    val matchedSize: Long = 0,
    val indexedItems: Long = 0,
)

/** A thumbnail request's outcome. */
sealed interface Thumb {
    class Image(val bytes: ByteArray) : Thumb
    /** The file has none (not an image, refused, or gone). */
    data object None : Thumb
    /** Its Device is busy or asleep: ask again later. */
    data object Later : Thumb
}

/** One Volume of a [SourceDevice]. */
data class SourceVolume(
    val id: Long,
    val mountPoint: String,
    /** The folders indexed on this Volume (an SD card's own folder, not just its Mount Point). */
    val indexRoots: List<String>,
    val filesystem: String?,
    val items: Long,
    val folders: Long,
    val size: Long,
    /** Hidden from search (still indexed by its Agent). */
    val hidden: Boolean,
    /** Capacity and hardware as the Agent reported them. */
    val disk: Disk?,
    /** Volume Properties by key, as the Agent reported them (docs/volume-properties.md). */
    val properties: Map<String, PropValue> = emptyMap(),
)

/** A Volume's disk; text fields are null when the Agent couldn't see them. */
data class Disk(
    val label: String?,
    val totalBytes: Long?,
    val freeBytes: Long?,
    val model: String?,
    val serial: String?,
    val bus: String?,
    val usbSpeedMbps: Int?,
    val port: String?,
    val removable: Boolean,
    val rotational: Boolean?,
    val health: String?,
    val temperatureC: Int?,
    val firmware: String?,
    val powerOnHours: Long?,
    val powerCycles: Long?,
    val wearPercent: Int?,
    val badSectors: Long?,
    val device: String?,
) {
    /** "“Data” · WD Red · SATA (ata3) · HDD · 34 °C". */
    fun facts(): String = listOfNotNull(
        label?.let { "“$it”" },
        model,
        bus?.let { b ->
            val name = if (b == "usb" && usbSpeedMbps != null) "USB ${usbSpeedMbps / 1000.0} Gbit/s".replace(".0 ", " ") else b.uppercase()
            port?.let { "$name ($it)" } ?: name
        },
        rotational?.let { if (it) "HDD" else "SSD" },
        "removable".takeIf { removable },
    ).joinToString(" · ")

    /** "Health: OK · On for: 4 years 8 months 3 days · Cycles: 6,364 · Wear: 7 % · Bad sectors: 0 · Temp: 36 °C". */
    fun smart(): String = listOfNotNull(
        health?.let { "Health: ${if (it == "ok") "OK" else it.uppercase()}" },
        powerOnHours?.let { "On for: ${VolumeProps.span(it * 60)}" },
        powerCycles?.let { "Cycles: %,d".format(it) },
        wearPercent?.let { "Wear: $it %" },
        badSectors?.let { "Bad sectors: %,d".format(it) },
        temperatureC?.let { "Temp: $it °C" },
    ).joinToString(" · ")

    /** Every known field with its label (the serial number only appears here). */
    fun fields(): List<Pair<String, String>> = listOfNotNull(
        label?.let { "Label" to it },
        model?.let { "Model" to it },
        serial?.let { "Serial number" to it },
        firmware?.let { "Firmware" to it },
        bus?.let { "Connection" to it.uppercase() },
        port?.let { "Port" to it },
        rotational?.let { "Type" to if (it) "Hard disk (HDD)" else "Solid state (SSD)" },
        ("Removable" to "yes").takeIf { removable },
        health?.let { "Health" to if (it == "ok") "OK" else it },
        powerOnHours?.let { "Power-on time" to "${VolumeProps.span(it * 60)} (%,d h)".format(it) },
        powerCycles?.let { "Power cycles" to "%,d".format(it) },
        wearPercent?.let { "Wear" to "$it %" },
        badSectors?.let { "Bad sectors" to "%,d".format(it) },
        temperatureC?.let { "Temperature" to "$it °C" },
        device?.let { "Device" to it },
    )

    companion object {
        fun parse(o: org.json.JSONObject): Disk {
            fun s(k: String) = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
            fun l(k: String) = if (o.isNull(k)) null else o.optLong(k)
            return Disk(
                label = s("label"),
                totalBytes = l("total_bytes"),
                freeBytes = l("free_bytes"),
                model = s("model"),
                serial = s("serial"),
                bus = s("bus"),
                usbSpeedMbps = l("usb_speed_mbps")?.toInt(),
                port = s("port"),
                removable = o.optBoolean("removable"),
                rotational = if (o.isNull("rotational")) null else o.optBoolean("rotational"),
                health = s("health"),
                temperatureC = l("temperature_c")?.toInt(),
                firmware = s("firmware"),
                powerOnHours = l("power_on_hours"),
                powerCycles = l("power_cycles"),
                wearPercent = l("wear_percent")?.toInt(),
                badSectors = l("bad_sectors"),
                device = s("device"),
            )
        }
    }
}

/** A Device with its owner and Volumes (`GET /api/v1/sources`). */
data class SourceDevice(
    val id: Long,
    val name: String,
    val owner: String,
    val online: Boolean,
    /** offline, online, syncing, sending */
    val state: String,
    val rateBps: Long?,
    val revoked: Boolean,
    val lastSeenNs: Long?,
    val lastSyncedNs: Long?,
    val volumes: List<SourceVolume>,
)

/** The token was refused (revoked, or the Server was reset): log in again. */
class Unauthorized : IOException("not logged in")

/** The Server's HTTP API, at the address the Agent enrolled with. */
object SearchApi {
    private const val TIMEOUT_MS = 15_000

    /** `wss://host:port/api/v1/sync` → `https://host:port`. */
    fun baseUrl(context: Context): String? {
        if (Demo.on) return Demo.BASE
        val raw = File(Agent.stateDir(context), "server.url").takeIf { it.exists() }?.readText()?.trim() ?: return null
        val u = URI(raw)
        val scheme = if (u.scheme == "ws") "http" else "https"
        val port = if (u.port == -1) "" else ":${u.port}"
        return "$scheme://${u.host}$port"
    }

    private fun open(url: String): HttpURLConnection =
        if (Demo.on) Demo.offline() else (URI(url).toURL().openConnection() as HttpURLConnection).apply {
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

    fun search(base: String, token: String, query: String, offset: Int, count: Int, sort: SortState = SortState()): Page {
        if (Demo.on) return Demo.search(query, offset, count, sort)
        val q = URLEncoder.encode(query, "UTF-8")
        val c = open("$base/api/v1/search?q=$q&offset=$offset&count=$count&sort=${sort.key.param}&desc=${sort.descending}")
        try {
            c.setRequestProperty("Authorization", "Bearer $token")
            when (c.responseCode) {
                200 -> {}
                401 -> throw Unauthorized()
                // A Query the Server can't run: show its reason (unsupported Filter, bad value).
                400 -> throw IOException(
                    runCatching { JSONObject(c.errorStream.bufferedReader().readText()).getString("error") }
                        .getOrDefault("Invalid search"),
                )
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
                    id = o.optJSONArray("id")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty(),
                    volumeParentPath = o.optString("volume_parent_path").takeIf { !o.isNull("volume_parent_path") && it.isNotEmpty() },
                )
            }
            return Page(
                json.optLong("total"),
                hits,
                matchedSize = json.optJSONObject("matched")?.optLong("size") ?: 0,
                indexedItems = json.optJSONObject("indexed")?.optLong("items") ?: 0,
            )
        } finally {
            c.disconnect()
        }
    }

    /** A small preview of an image on any Device (the Server asks the Device, waking it if needed). */
    fun thumbnail(base: String, token: String, h: Hit, size: Int): Thumb {
        if (h.id.size != 3) return Thumb.None
        if (Demo.on) return Demo.thumbnail(h, size)
        val (d, v, l) = h.id
        val c = open("$base/api/v1/entries/$d/$v/$l/thumbnail?size=$size")
        c.readTimeout = 40_000 // waking a sleeping phone takes up to ~25 s
        try {
            c.setRequestProperty("Authorization", "Bearer $token")
            return when (c.responseCode) {
                200 -> Thumb.Image(c.inputStream.use { it.readBytes() })
                401 -> throw Unauthorized()
                429, 502, 503, 504 -> Thumb.Later
                else -> Thumb.None
            }
        } finally {
            c.disconnect()
        }
    }

    /** Fetches a File from the Device that has it into [dest], calling [progress] with bytes so far. */
    fun download(base: String, token: String, h: Hit, dest: File, progress: (Long) -> Unit) {
        require(h.id.size == 3) { "no id" }
        val (d, v, l) = h.id
        val c = open("$base/api/v1/entries/$d/$v/$l/content")
        c.readTimeout = 60_000
        try {
            c.setRequestProperty("Authorization", "Bearer $token")
            when (c.responseCode) {
                200 -> {}
                401 -> throw Unauthorized()
                404 -> throw IOException("The file is gone or can't be shared from ${h.device}")
                403 -> throw IOException("${h.device} doesn't allow opening its files")
                503, 504 -> throw IOException("${h.device} didn't answer; is it on?")
                else -> throw IOException("Download failed: HTTP ${c.responseCode}")
            }
            dest.parentFile?.mkdirs()
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        progress(total)
                    }
                }
            }
        } catch (e: IOException) {
            dest.delete()
            throw e
        } finally {
            c.disconnect()
        }
    }

    /** A remote Entry name as a harmless local file name: no folders, `..` or reserved characters. */
    fun safeName(name: String): String {
        val last = name.substringAfterLast('/').substringAfterLast('\\')
        val clean = last.map { if (it.isISOControl() || it in "<>:\"|?*") '_' else it }.joinToString("").trim(' ', '.')
        return clean.ifEmpty { "file" }
    }

    /** Devices and Volumes; all Users' Devices when [admin] comes back true. */
    fun sources(base: String, token: String): Pair<Boolean, List<SourceDevice>> {
        if (Demo.on) return Demo.sources()
        val c = open("$base/api/v1/sources")
        try {
            c.setRequestProperty("Authorization", "Bearer $token")
            when (c.responseCode) {
                200 -> {}
                401 -> throw Unauthorized()
                else -> throw IOException("Sources failed: HTTP ${c.responseCode}")
            }
            val json = JSONObject(c.inputStream.bufferedReader().readText())
            val arr = json.getJSONArray("devices")
            val devices = (0 until arr.length()).map { i ->
                val d = arr.getJSONObject(i)
                val vols = d.getJSONArray("volumes")
                SourceDevice(
                    id = d.optLong("id"),
                    name = d.optString("name"),
                    owner = d.optString("owner"),
                    online = d.optString("availability") == "online",
                    state = d.optString("state").ifEmpty { if (d.optString("availability") == "online") "online" else "offline" },
                    rateBps = if (d.isNull("rate_bps")) null else d.optLong("rate_bps"),
                    revoked = d.optBoolean("revoked"),
                    lastSeenNs = if (d.isNull("last_seen_ns")) null else d.optLong("last_seen_ns"),
                    lastSyncedNs = if (d.isNull("last_synced_ns")) null else d.optLong("last_synced_ns"),
                    volumes = (0 until vols.length()).map { j ->
                        val v = vols.getJSONObject(j)
                        SourceVolume(
                            id = v.optLong("volume_id"),
                            hidden = v.optBoolean("hidden"),
                            disk = v.optJSONObject("disk")?.let { Disk.parse(it) },
                            mountPoint = v.optString("mount_point"),
                            indexRoots = v.optJSONArray("index_roots")?.let { a ->
                                (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
                            }.orEmpty(),
                            filesystem = if (v.isNull("filesystem")) null else v.optString("filesystem"),
                            items = v.optLong("items"),
                            folders = v.optLong("folders"),
                            size = v.optLong("size"),
                            properties = VolumeProps.parse(v.optJSONObject("properties")),
                        )
                    },
                )
            }
            return json.optBoolean("admin") to devices
        } finally {
            c.disconnect()
        }
    }

    /** Hides a Volume from search or shows it again (owner or admin). */
    fun setVolumeHidden(base: String, token: String, device: Long, volume: Long, hidden: Boolean) {
        val c = open("$base/api/v1/sources/hidden")
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("device_id", device).put("volume_id", volume).put("hidden", hidden)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            when (c.responseCode) {
                204 -> {}
                401 -> throw Unauthorized()
                403 -> throw IOException("Only the Device's owner or an admin can change this")
                else -> throw IOException("Failed: HTTP ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }
}
