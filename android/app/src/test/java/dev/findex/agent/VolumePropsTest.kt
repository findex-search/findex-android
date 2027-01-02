package dev.findex.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VolumePropsTest {
    @Test
    fun labelsByTablePatternAndGenericRule() {
        assertEquals("Conversion status", PropLabels.label("partition.bitlocker.conversion"))
        assertEquals("Temperature sensor 2", PropLabels.label("nvme.temperature_sensor_2_c"))
        assertEquals("Example health note", PropLabels.label("x.example.health_note"))
        assertEquals("Pool read errors", PropLabels.label("zfs.pool.read_errors_count"))
        assertEquals("New thing ID", PropLabels.label("disk.new_thing_id"))
        assertEquals("Device 3: size", PropLabels.label("fs.btrfs.device.3.size_bytes"))
        assertEquals("Reallocated Sectors Count", PropLabels.smartName("reallocated_sector_ct"))
        assertEquals("Some New Attr", PropLabels.smartName("some_new_attr"))
        assertEquals("5 Reallocated Sectors Count (raw)", VolumeProps.label("smart.005_reallocated_sector_ct.raw"))
    }

    @Test
    fun sentenceCasesEnumLikeValues() {
        assertEquals("Fully decrypted", PropLabels.text("partition.bitlocker.conversion", "fully_decrypted"))
        assertEquals("XTS AES 128", PropLabels.text("partition.bitlocker.method", "xts_aes_128"))
        assertEquals("OS", PropLabels.text("partition.bitlocker.volume_type", "os"))
        assertEquals("NVMe", PropLabels.text("disk.bus", "nvme"))
        assertEquals("basic_data", PropLabels.text("partition.name", "basic_data"))
        assertEquals("raid1", PropLabels.text("fs.btrfs.data_profile", "raid1"))
    }

    @Test
    fun everyKnownKeyHasALabel() {
        val text = javaClass.getResourceAsStream("/property-keys.json")!!.bufferedReader().use { it.readText() }
        val keys = JSONArray(text).let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue(keys.size > 380)
        val missing = keys.filter { key ->
            val l = VolumeProps.label(key)
            assertNotEquals(key, key, l)
            assertFalse(key, l.contains('_'))
            val patterned = key.startsWith("fs.btrfs.device.") || key.startsWith("nvme.temperature_sensor_")
            !VolumeProps.isSmartAttribute(key) && !patterned && !PropLabels.hasExplicitLabel(key)
        }
        assertEquals(emptyList<String>(), missing)
    }

    @Test
    fun formatsByUnitSuffix() {
        val us = Locale.US
        assertEquals("1.5 KB (1,536 bytes)", VolumeProps.format("partition.free_bytes", PropValue.IntV(1536), us))
        assertEquals("41 °C", VolumeProps.format("disk.temperature_c", PropValue.IntV(41), us))
        assertEquals("7 %", VolumeProps.format("nvme.percentage_used_pct", PropValue.IntV(7), us))
        assertEquals("1 year 10 months 16 days (16,459 h)", VolumeProps.format("smart.power_on_hours", PropValue.IntV(16_459), us))
        assertEquals("1 hour 30 minutes (90 min)", VolumeProps.format("nvme.controller_busy_minutes", PropValue.IntV(90), us))
        assertEquals("0 minutes", VolumeProps.span(0))
        val now = 60_000L * 1_000_000
        assertEquals("just now", VolumeProps.ago((now - 30_000) * 1_000_000, now))
        assertEquals("3 days 4 hours ago", VolumeProps.ago((now - (3 * 1440 + 4 * 60 + 9) * 60_000L) * 1_000_000, now))
        assertEquals("in 2 hours", VolumeProps.ago((now + 120 * 60_000L) * 1_000_000, now))
        assertEquals("12", VolumeProps.format("smart.error_log_count", PropValue.IntV(12), us))
        assertEquals("5,000 Mbit/s", VolumeProps.format("disk.usb_speed_mbps", PropValue.FloatV(5000.0), us))
        assertEquals("8.5 W", VolumeProps.format("nvme.max_power_w", PropValue.FloatV(8.5), us))
        assertEquals("Yes", VolumeProps.format("smart.passed", PropValue.FlagV(true), us))
        assertEquals("ABCD-1234", VolumeProps.format("fs.serial", PropValue.IntV(0xABCD1234), us))
        assertTrue(VolumeProps.format("fs.created_at", PropValue.TimeV(1_700_000_000_000_000_000), us).contains(" ago (11/1"))
    }

    @Test
    fun groupsAndCopies() {
        val json = JSONObject(
            """{"smart.passed":{"type":"flag","value":true},"partition.label":{"type":"text","value":"Data"},
               "fs.btrfs.csum_type":{"type":"text","value":"crc32c"},"disk.odd":{"type":"blob","value":7}}""",
        )
        val groups = VolumeProps.groups(VolumeProps.parse(json), Locale.US)
        assertEquals(listOf("disk", "fs.btrfs", "partition", "smart"), groups.map { it.id })
        assertEquals("SMART", groups.last().title)
        val label = groups.first { it.id == "partition" }.rows.single()
        assertEquals("Label: Data", label.line)
        assertEquals("partition.label: Data", label.rawLine)
        assertEquals("[Partition]\nLabel: Data", VolumeProps.allText(groups.filter { it.id == "partition" }))
        assertEquals(
            "disk.odd: 7\nfs.btrfs.csum_type: crc32c\npartition.label: Data\nsmart.passed: true",
            VolumeProps.rawAllText(groups),
        )
    }
}
