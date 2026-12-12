package dev.findex.agent

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Demo mode for screenshots: neutral fixture data instead of the Server, and no writes to the
 * enrollment, token or settings. Only on when the launching intent carries `--ez demo true`;
 * never persisted, and every launch without the extra switches it off again.
 */
object Demo {
    const val EXTRA = "demo"
    const val BASE = "https://findex.example"
    const val TOKEN = "demo"
    const val STATUS = "Synced Internal storage, SD card: 48,213 files, 3,904 folders"

    @Volatile
    var on: Boolean = false
        private set

    fun takeIntent(i: Intent?) {
        on = i?.getBooleanExtra(EXTRA, false) == true
    }

    /** Throws for anything demo mode has no fixture for, so nothing reaches the network. */
    fun offline(): Nothing = throw IOException("Not available in demo mode")

    private const val NS = 1_000_000L
    private const val DAY_MS = 86_400_000L
    private const val KB = 1024L
    private const val MB = 1024L * KB
    private const val GB = 1024L * MB
    private const val TB = 1024L * GB

    private val now = System.currentTimeMillis()

    private val devices = listOf("laptop", "nas", "phone")

    private fun entry(device: Int, parent: String, name: String, size: Long?, daysAgo: Double, online: Boolean = true) = Hit(
        device = devices[device],
        parentPath = parent,
        name = name,
        folder = size == null,
        size = size,
        modifiedNs = (now - (daysAgo * DAY_MS).toLong()) * NS,
        online = online,
        id = listOf(device.toLong() + 1, 1, name.hashCode().toLong() and 0xffffff),
    )

    private const val DOCS = "C:\\Users\\alex\\Documents"
    private const val PICS = "C:\\Users\\alex\\Pictures\\Holidays 2026"
    private const val CAMERA = "/storage/emulated/0/DCIM/Camera"

    private val hits: List<Hit> = listOf(
        entry(0, "C:\\Users\\alex", "Documents", null, 0.2),
        entry(0, DOCS, "Taxes 2026", null, 3.0),
        entry(0, DOCS, "Projects", null, 1.0),
        entry(0, "$DOCS\\Taxes 2026", "Tax return 2026.pdf", 842 * KB, 3.1),
        entry(0, "$DOCS\\Taxes 2026", "Receipts.xlsx", 96 * KB, 5.4),
        entry(0, DOCS, "Budget 2027.xlsx", 58 * KB, 0.8),
        entry(0, DOCS, "Lease agreement.pdf", 2 * MB + 310 * KB, 210.0),
        entry(0, "$DOCS\\Projects", "Garden plan.docx", 1 * MB + 120 * KB, 14.0),
        entry(0, "$DOCS\\Projects", "Kitchen renovation.pptx", 18 * MB + 400 * KB, 32.0),
        entry(0, DOCS, "Recipes.md", 12 * KB, 2.5),
        entry(0, PICS, "Beach sunset.jpg", 4 * MB + 512 * KB, 120.0),
        entry(0, PICS, "Harbour panorama.jpg", 11 * MB + 200 * KB, 121.0),
        entry(0, PICS, "Old town.heic", 2 * MB + 900 * KB, 122.0),
        entry(0, "C:\\Users\\alex\\Downloads", "ubuntu-26.04-desktop-amd64.iso", 6 * GB + 300 * MB, 40.0),
        entry(0, "C:\\Users\\alex\\Downloads", "Manual - washing machine.pdf", 3 * MB + 70 * KB, 75.0),
        entry(1, "/mnt/pool", "media", null, 0.5),
        entry(1, "/mnt/pool/media", "Music", null, 6.0),
        entry(1, "/mnt/pool/media", "Movies", null, 9.0),
        entry(1, "/mnt/pool/media/Music/Aurora Lane - Northern Lights", "01 - First Light.flac", 38 * MB + 600 * KB, 400.0),
        entry(1, "/mnt/pool/media/Music/Aurora Lane - Northern Lights", "02 - Glacier.flac", 41 * MB + 100 * KB, 400.0),
        entry(1, "/mnt/pool/media/Music/Aurora Lane - Northern Lights", "03 - Polar Night.flac", 35 * MB + 900 * KB, 400.0),
        entry(1, "/mnt/pool/media/Music/The Paper Kites Club", "Summer Roads.mp3", 8 * MB + 200 * KB, 610.0),
        entry(1, "/mnt/pool/media/Music/The Paper Kites Club", "Late Train.mp3", 7 * MB + 640 * KB, 610.0),
        entry(1, "/mnt/pool/media/Movies", "Mountain Documentary (2024).mkv", 14 * GB + 700 * MB, 300.0),
        entry(1, "/mnt/pool/media/Movies", "Family Trip 2025.mp4", 3 * GB + 120 * MB, 180.0),
        entry(1, "/mnt/pool/media/Photos/2025", "Wedding album.zip", 2 * GB + 800 * MB, 260.0),
        entry(1, "/mnt/pool/media/Photos/2025", "Snow forest.jpg", 6 * MB + 300 * KB, 330.0),
        entry(1, "/mnt/pool/media/Photos/2025", "Lighthouse.png", 9 * MB + 40 * KB, 335.0),
        entry(1, "/mnt/pool/backup", "laptop-2026-12-01.tar.zst", 182 * GB, 9.0),
        entry(1, "/mnt/pool/backup", "phone-2026-11-28.tar.zst", 46 * GB + 300 * MB, 12.0),
        entry(1, "/mnt/pool/books", "The Art of Unix Programming.epub", 1 * MB + 900 * KB, 900.0),
        entry(2, "/storage/emulated/0", "DCIM", null, 0.1),
        entry(2, CAMERA, "IMG_20261208_174512.jpg", 3 * MB + 800 * KB, 2.0, online = false),
        entry(2, CAMERA, "IMG_20261207_093021.jpg", 4 * MB + 100 * KB, 3.0, online = false),
        entry(2, CAMERA, "IMG_20261130_181455.jpg", 2 * MB + 950 * KB, 10.0, online = false),
        entry(2, CAMERA, "VID_20261124_160302.mp4", 210 * MB, 16.0, online = false),
        entry(2, "/storage/emulated/0/Download", "Boarding pass.pdf", 180 * KB, 4.0, online = false),
        entry(2, "/storage/emulated/0/Music", "Podcast - Episode 42.mp3", 54 * MB, 7.0, online = false),
        entry(2, "/storage/emulated/0/Documents", "Shopping list.txt", 2 * KB, 0.4, online = false),
        entry(2, "/storage/emulated/0/Pictures/Screenshots", "Screenshot_20261209.png", 640 * KB, 1.0, online = false),
    )

    private val filters = mapOf(
        "audio:" to setOf("mp3", "flac", "ogg", "m4a", "wav"),
        "zip:" to setOf("zip", "7z", "rar", "zst", "tar", "gz"),
        "doc:" to setOf("pdf", "docx", "xlsx", "pptx", "md", "txt", "epub"),
        "exe:" to setOf("exe", "msi", "apk"),
        "image:" to setOf("jpg", "jpeg", "png", "heic", "webp"),
        "video:" to setOf("mp4", "mkv", "avi", "mov"),
    )

    private fun matches(h: Hit, term: String): Boolean {
        val t = term.lowercase()
        val ext = h.name.substringAfterLast('.', "").lowercase()
        return when {
            t == "folder:" -> h.folder
            t in filters -> !h.folder && ext in filters.getValue(t)
            t.startsWith("device:") -> h.device == t.removePrefix("device:").trim('"')
            t.startsWith("location:") -> h.path.lowercase().startsWith(t.removePrefix("location:").trim('"'))
            else -> h.path.lowercase().contains(t.trim('"'))
        }
    }

    fun search(query: String, offset: Int, count: Int, sort: SortState): Page {
        val terms = Regex("\\S+:\"[^\"]*\"|\"[^\"]*\"|\\S+").findAll(query).map { it.value }.toList()
        val found = hits.filter { h -> terms.all { matches(h, it) } }
        val byKey: Comparator<Hit> = when (sort.key) {
            SortKey.NAME -> compareBy { it.name.lowercase() }
            SortKey.SIZE -> compareBy { it.size ?: -1 }
            SortKey.DATE -> compareBy { it.modifiedNs ?: 0 }
        }
        val sorted = found.sortedWith(if (sort.descending) byKey.reversed() else byKey)
        return Page(
            total = sorted.size.toLong(),
            hits = sorted.drop(offset).take(count),
            matchedSize = sorted.sumOf { it.size ?: 0 },
            indexedItems = 1_284_517,
        )
    }

    /** A soft gradient as a stand-in picture, coloured per file. */
    fun thumbnail(h: Hit, size: Int): Thumb {
        val bmp = createBitmap(size, size)
        val hue = (h.name.hashCode() and 0x7fffffff) % 360
        val a = android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.45f, 0.95f))
        val b = android.graphics.Color.HSVToColor(floatArrayOf(((hue + 50) % 360).toFloat(), 0.7f, 0.55f))
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), a, b, Shader.TileMode.CLAMP) }
        Canvas(bmp).drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return Thumb.Image(out.toByteArray())
    }

    private fun disk(label: String?, total: Long, free: Long, model: String, bus: String, rotational: Boolean, removable: Boolean = false) = Disk(
        label = label, totalBytes = total, freeBytes = free, model = model, serial = null, bus = bus,
        usbSpeedMbps = if (bus == "usb") 5000 else null, port = null, removable = removable, rotational = rotational,
        health = "ok", temperatureC = if (rotational) 34 else 41, firmware = null, powerOnHours = if (rotational) 18_420 else 6_310,
        powerCycles = if (rotational) 212 else 1_480, wearPercent = if (rotational) null else 4, badSectors = if (rotational) 0 else null,
        device = null,
    )

    private fun volume(id: Long, mount: String, fs: String, items: Long, size: Long, d: Disk?, roots: List<String> = emptyList()) = SourceVolume(
        id = id, mountPoint = mount, indexRoots = roots, filesystem = fs, items = items, folders = items / 9,
        size = size, hidden = false, disk = d, properties = d?.let { demoProps(mount, it) }.orEmpty(),
    )

    /** Made-up Volume Properties for the Properties screen. */
    private fun demoProps(mount: String, d: Disk): Map<String, PropValue> = buildMap {
        d.label?.let { put("partition.label", PropValue.TextV(it)) }
        d.totalBytes?.let { put("partition.total_bytes", PropValue.IntV(it)) }
        d.freeBytes?.let { put("partition.free_bytes", PropValue.IntV(it)) }
        put("partition.style", PropValue.TextV("gpt"))
        put("fs.read_only", PropValue.FlagV(false))
        put("fs.uuid", PropValue.TextV("4f1c2a9e-${mount.length}0b7-4e21-9a6d-1c3f5e7a9b20"))
        d.model?.let { put("disk.model", PropValue.TextV(it)) }
        d.bus?.let { put("disk.bus", PropValue.TextV(it)) }
        d.rotational?.let { put("disk.rotational", PropValue.FlagV(it)) }
        put("smart.passed", PropValue.FlagV(true))
        d.temperatureC?.let { put("disk.temperature_c", PropValue.IntV(it.toLong())) }
        d.powerOnHours?.let { put("smart.power_on_hours", PropValue.IntV(it)) }
        d.powerCycles?.let { put("smart.power_cycle_count", PropValue.IntV(it)) }
        if (d.rotational == true) put("smart.005_reallocated_sector_ct.raw", PropValue.IntV(0))
        d.wearPercent?.let { put("nvme.percentage_used_pct", PropValue.IntV(it.toLong())) }
    }

    fun sources(): Pair<Boolean, List<SourceDevice>> {
        val ns = now * NS
        return true to listOf(
            SourceDevice(
                id = 1, name = "laptop", owner = "alex", online = true, state = "online", rateBps = null, revoked = false,
                lastSeenNs = ns, lastSyncedNs = ns - 1_200_000 * NS,
                volumes = listOf(
                    volume(1, "C:\\", "NTFS", 612_408, 389 * GB, disk("Windows", 1 * TB, 402 * GB, "Samsung 990 PRO", "nvme", false)),
                    volume(2, "D:\\", "NTFS", 98_221, 1 * TB + 210 * GB, disk("Data", 2 * TB, 690 * GB, "WD Blue SA510", "sata", false)),
                ),
            ),
            SourceDevice(
                id = 2, name = "nas", owner = "alex", online = true, state = "syncing", rateBps = 48_000_000, revoked = false,
                lastSeenNs = ns, lastSyncedNs = ns - 3_600_000 * NS,
                volumes = listOf(
                    volume(3, "/mnt/pool", "btrfs", 1_204_877, 9 * TB + 300 * GB, disk("pool", 16 * TB, 6 * TB + 400 * GB, "WD Red Plus", "sata", true), listOf("/mnt/pool/media", "/mnt/pool/backup", "/mnt/pool/books")),
                    volume(4, "/mnt/usb-archive", "ext4", 210_554, 3 * TB + 100 * GB, disk("archive", 4 * TB, 820 * GB, "Seagate Expansion", "usb", true, removable = true)),
                ),
            ),
            SourceDevice(
                id = 3, name = "phone", owner = "alex", online = false, state = "offline", rateBps = null, revoked = false,
                lastSeenNs = ns - 2 * 3_600_000 * NS, lastSyncedNs = ns - 2 * 3_600_000 * NS,
                volumes = listOf(
                    volume(5, "/storage/emulated/0", "f2fs", 48_213, 71 * GB, disk("Internal storage", 256 * GB, 162 * GB, "UFS 3.1", "ufs", false)),
                    volume(6, "/storage/1A2B-3C4D", "exfat", 3_904, 22 * GB, disk("SD card", 128 * GB, 104 * GB, "microSD", "sd", false, removable = true)),
                ),
            ),
        )
    }

    /** What to sync, as on a typical phone. */
    val volumes = listOf("/storage/emulated/0" to "Internal storage", "/storage/1A2B-3C4D" to "SD card")
}
