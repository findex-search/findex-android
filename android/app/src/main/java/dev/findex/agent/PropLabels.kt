package dev.findex.agent

import org.json.JSONObject

/**
 * Human labels for Volume Property keys and values. The tables live in `property-labels.json`
 * (a Java resource), an identical copy of the one in findex-desktop and findex-webui. Keys
 * without an explicit label get a generic one: group prefix dropped, unit suffix stripped,
 * `_`/`.` as spaces, sentence case.
 */
object PropLabels {
    private class Table(
        val labels: Map<String, String>,
        val btrfsDevice: Map<String, String>,
        val smartNames: Map<String, String>,
        val acronyms: Map<String, String>,
        val enumKeys: Set<String>,
        val freeText: Set<String>,
    )

    private val table: Table by lazy { load() }

    private fun load(): Table {
        val text = PropLabels::class.java.getResourceAsStream("/property-labels.json")
            ?.bufferedReader()?.use { it.readText() } ?: "{}"
        val o = JSONObject(text)
        fun map(k: String): Map<String, String> = o.optJSONObject(k)?.let { m ->
            m.keys().asSequence().associateWith { m.optString(it) }
        }.orEmpty()
        fun set(k: String): Set<String> = o.optJSONArray(k)?.let { a ->
            (0 until a.length()).map { a.optString(it) }.toSet()
        }.orEmpty()
        return Table(map("labels"), map("btrfs_device"), map("smart_names"), map("acronyms"), set("enum_keys"), set("free_text"))
    }

    /** Unit suffixes, stripped from generic labels (the value carries the unit). */
    val UNIT_SUFFIXES = listOf("_bytes", "_c", "_pct", "_hours", "_minutes", "_count", "_at", "_mbps", "_rpm", "_w")

    private val SNAKE = Regex("^[a-z][a-z0-9]*(_[a-z0-9]+)+$")
    private val ENUM_VALUE = Regex("^[a-z0-9_]+$")
    private val BTRFS_DEVICE = Regex("^fs\\.btrfs\\.device\\.(\\d+)\\.([a-z0-9_]+)$")
    private val SENSOR = Regex("^nvme\\.temperature_sensor_(\\d+)_c$")

    private fun word(w: String): String = table.acronyms[w.lowercase()] ?: w
    private fun capital(s: String): String = s.replaceFirstChar { it.uppercaseChar() }

    /** `fully_decrypted` → "Fully decrypted", `xts_aes_128` → "XTS AES 128". */
    fun sentence(s: String): String = capital(s.split('_', '.', ' ').filter { it.isNotEmpty() }.joinToString(" ") { word(it) })

    /** A SMART attribute's name as smartctl reports it (`reallocated_sector_ct`), properly cased. */
    fun smartName(name: String): String =
        table.smartNames[name] ?: name.split('_').filter { it.isNotEmpty() }.joinToString(" ") { capital(word(it)) }

    private fun generic(key: String): String {
        val group = VolumeProps.groupOf(key)
        var rest = if (key.startsWith("$group.")) key.substring(group.length + 1) else key
        UNIT_SUFFIXES.firstOrNull { rest.endsWith(it) && rest.length > it.length }?.let { rest = rest.dropLast(it.length) }
        return sentence(rest)
    }

    /** The label of a key: explicit, by pattern, or generic; the key itself only if all fail. */
    fun label(key: String): String {
        table.labels[key]?.let { return it }
        BTRFS_DEVICE.matchEntire(key)?.let { m ->
            val field = m.groupValues[2]
            val what = table.btrfsDevice[field] ?: sentence(field.removeSuffix("_count")).lowercase()
            return "Device ${m.groupValues[1]}: $what"
        }
        SENSOR.matchEntire(key)?.let { return "Temperature sensor ${it.groupValues[1]}" }
        return generic(key).ifEmpty { key }
    }

    /** A text value as shown: enum-like snake_case values sentence-cased, anything else as is. */
    fun text(key: String, t: String): String {
        val last = key.substringAfterLast('.')
        val enumLike = key in table.enumKeys && ENUM_VALUE.matches(t)
        return if (enumLike || (SNAKE.matches(t) && last !in table.freeText)) sentence(t) else t
    }

    /** Whether the key has an explicit label (for tests). */
    fun hasExplicitLabel(key: String): Boolean = key in table.labels
}
