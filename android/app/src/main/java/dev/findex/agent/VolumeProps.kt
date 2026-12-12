package dev.findex.agent

import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** One Volume Property value as `GET /api/v1/sources` reports it: `{"type": "int", "value": 5}`. */
sealed interface PropValue {
    /** The value as reported, for "Copy raw". */
    val raw: String

    data class IntV(val value: Long) : PropValue { override val raw get() = value.toString() }
    data class FloatV(val value: Double) : PropValue { override val raw get() = value.toString() }
    data class TextV(val value: String) : PropValue { override val raw get() = value }
    data class FlagV(val value: Boolean) : PropValue { override val raw get() = value.toString() }

    /** Unix ns. */
    data class TimeV(val ns: Long) : PropValue { override val raw get() = ns.toString() }

    /** A type this version doesn't know; shown as such rather than failing the whole list. */
    data class Unknown(val type: String, override val raw: String) : PropValue
}

/** One shown row: its key, label, formatted value and raw value. */
data class PropRow(val key: String, val label: String, val value: String, val raw: String) {
    /** "Label: Value". */
    val line get() = "$label: $value"

    /** "key: raw". */
    val rawLine get() = "$key: $raw"
}

/** A tab of the Properties screen: a key-prefix group and its rows in key order. */
data class PropGroup(val id: String, val title: String, val rows: List<PropRow>)

/**
 * Volume Properties: grouping by key prefix, labels (PropLabels) and units. Key naming follows
 * docs/volume-properties.md: lowercase dotted groups, unit suffixes. Unknown keys are always
 * shown, never dropped.
 */
object VolumeProps {
    private val GROUPS = mapOf(
        "partition" to "Partition",
        "disk" to "Disk",
        "smart" to "SMART",
        "nvme" to "NVMe health",
        "fs" to "Filesystem",
        "fs.btrfs" to "btrfs",
        "fs.ntfs" to "NTFS",
        "fs.ext4" to "ext4",
        "disk.mmc" to "SD / eMMC card",
        "device" to "Device",
        "x" to "Custom",
    )

    /** Second-level prefixes that get a tab of their own. */
    private val SUBGROUPS = setOf("fs.btrfs", "fs.ntfs", "fs.ext4", "disk.mmc")

    private val SMART_ATTR = Regex("^smart\\.(\\d{3})(?:_([a-z0-9_]+))?\\.([a-z]+)$")

    private val UNITS = listOf(
        "_c" to "°C", "_hours" to "h", "_minutes" to "min", "_pct" to "%",
        "_mbps" to "Mbit/s", "_rpm" to "rpm", "_w" to "W",
    )

    /** The group a key belongs to: `fs.btrfs.csum_type` → `fs.btrfs`, `smart.passed` → `smart`. */
    fun groupOf(key: String): String {
        val parts = key.split('.')
        val two = parts.take(2).joinToString(".")
        return if (parts.size > 2 && two in SUBGROUPS) two else parts[0]
    }

    fun groupTitle(group: String): String = GROUPS[group] ?: group

    /** Whether the key is a SMART attribute (`smart.005_reallocated_sector_ct.raw`). */
    fun isSmartAttribute(key: String): Boolean = SMART_ATTR.matches(key)

    /** Human label of a key: SMART attribute, explicit, by pattern, or generic. */
    fun label(key: String): String {
        SMART_ATTR.matchEntire(key)?.let { m ->
            return "${m.groupValues[1].toInt()} ${PropLabels.smartName(m.groupValues[2])} (${m.groupValues[3]})"
        }
        return PropLabels.label(key)
    }

    /** "1.5 GB", binary units like the web UI. */
    fun size(bytes: Long, locale: Locale = Locale.getDefault()): String {
        val units = listOf("B", "KB", "MB", "GB", "TB", "PB")
        var v = bytes.toDouble()
        var u = 0
        while (v >= 1024 && u < units.size - 1) {
            v /= 1024
            u++
        }
        val digits = if (u == 0 || v >= 100) 0 else 1
        return String.format(locale, "%.${digits}f %s", v, units[u])
    }

    /** The value with its unit, from the key's suffix and the value's type. */
    fun format(key: String, p: PropValue, locale: Locale = Locale.getDefault()): String {
        fun num(v: Number) = if (v is Double) String.format(locale, "%,.2f", v).trimEnd('0').trimEnd('.', ',') else String.format(locale, "%,d", v)
        return when (p) {
            is PropValue.FlagV -> if (p.value) "Yes" else "No"
            is PropValue.TextV -> PropLabels.text(key, p.value)
            is PropValue.TimeV -> DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(p.ns / 1_000_000))
            is PropValue.Unknown -> "${p.raw} (${p.type})"
            is PropValue.IntV, is PropValue.FloatV -> {
                val v: Number = if (p is PropValue.IntV) p.value else (p as PropValue.FloatV).value
                when {
                    key.endsWith("_bytes") -> "${size(v.toLong(), locale)} (${num(v)} bytes)"
                    key == "fs.serial" && p is PropValue.IntV ->
                        p.value.toString(16).uppercase(Locale.ROOT).padStart(8, '0').let { "${it.dropLast(4)}-${it.takeLast(4)}" }
                    else -> UNITS.firstOrNull { key.endsWith(it.first) }?.let { "${num(v)} ${it.second}" } ?: num(v)
                }
            }
        }
    }

    /** Parses `{"key": {"type": …, "value": …}}`. */
    fun parse(o: JSONObject?): Map<String, PropValue> {
        if (o == null) return emptyMap()
        return o.keys().asSequence().mapNotNull { k ->
            val e = o.optJSONObject(k) ?: return@mapNotNull null
            val v = e.opt("value")
            val p = when (val type = e.optString("type")) {
                "int" -> PropValue.IntV(e.optLong("value"))
                "float" -> PropValue.FloatV(e.optDouble("value"))
                "text" -> PropValue.TextV(e.optString("value"))
                "flag" -> PropValue.FlagV(e.optBoolean("value"))
                "time" -> PropValue.TimeV(e.optLong("value"))
                else -> PropValue.Unknown(type, v?.toString().orEmpty())
            }
            k to p
        }.toMap()
    }

    /** Properties grouped into tabs, tabs and rows in key order. */
    fun groups(props: Map<String, PropValue>, locale: Locale = Locale.getDefault()): List<PropGroup> =
        props.keys.sorted().groupBy { groupOf(it) }.map { (g, keys) ->
            PropGroup(g, groupTitle(g), keys.map { k -> props.getValue(k).let { PropRow(k, label(k), format(k, it, locale), it.raw) } })
        }

    /** "Copy all": every tab under a `[Title]` header, rows as "Label: Value". */
    fun allText(groups: List<PropGroup>): String =
        groups.joinToString("\n\n") { g -> "[${g.title}]\n" + g.rows.joinToString("\n") { it.line } }

    /** "Copy raw all": every property as "key: raw", sorted by key. */
    fun rawAllText(groups: List<PropGroup>): String =
        groups.flatMap { it.rows }.sortedBy { it.key }.joinToString("\n") { it.rawLine }
}
