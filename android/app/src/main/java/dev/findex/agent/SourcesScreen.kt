package dev.findex.agent

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Devices and their Volumes, like Settings → Sources in the web UI (admins see everyone's). */
@Composable
fun SourcesScreen() {
    val ctx = LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<Pair<Boolean, List<SourceDevice>>?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(reload) {
        val base = SearchApi.baseUrl(ctx)
        val token = TokenStore.load(ctx)
        if (base == null || token == null) {
            error = "Log in on the Search tab first."
            return@LaunchedEffect
        }
        try {
            state = withContext(Dispatchers.IO) { SearchApi.sources(base, token) }
            error = ""
        } catch (e: IOException) {
            error = e.message ?: "failed"
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (state?.first == true) "All Devices of all Users" else "Your Devices", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { reload++ }) { Text("Refresh") }
        }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        val admin = state?.first == true
        Text(
            "\"In search\" hides a Volume from everyone's search; its Entries stay. What gets indexed is " +
                "chosen on each Device (here: the Sync tab).",
            style = MaterialTheme.typography.bodySmall,
        )
        val scope = rememberCoroutineScope()
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state?.second.orEmpty()) { d ->
                DeviceCard(d, admin) { v, inSearch ->
                    scope.launch {
                        val base = SearchApi.baseUrl(ctx)
                        val token = TokenStore.load(ctx)
                        if (base == null || token == null) return@launch
                        error = try {
                            withContext(Dispatchers.IO) { SearchApi.setVolumeHidden(base, token, d.id, v.id, !inSearch) }
                            ""
                        } catch (e: IOException) {
                            e.message ?: "failed"
                        }
                        reload++
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(d: SourceDevice, admin: Boolean, setInSearch: (SourceVolume, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val size = { b: Long -> Formatter.formatShortFileSize(ctx, b) }
    val seen = d.lastSeenNs?.let { DateUtils.getRelativeTimeSpanString(it / 1_000_000) } ?: "never"
    val synced = d.lastSyncedNs?.let { DateUtils.getRelativeTimeSpanString(it / 1_000_000) } ?: "never"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                (if (d.state == "offline") "○ " else "● ") + d.name + (if (admin) "  ·  ${d.owner}" else "") +
                    (if (d.revoked) "  ·  revoked" else ""),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "${stateText(d)} · Last seen: $seen · Last synced: $synced · " +
                    "${d.volumes.sumOf { it.items }} items · ${size(d.volumes.sumOf { it.size })}",
                style = MaterialTheme.typography.bodySmall,
            )
            for (v in d.volumes) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "💽 ${v.indexRoots.joinToString(", ").ifEmpty { v.mountPoint }}${v.filesystem?.let { " ($it)" } ?: ""}: ${v.items} items, ${v.folders} folders, ${size(v.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text("In search", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = !v.hidden, onCheckedChange = { setInSearch(v, it) })
                }
                // Every Volume Property, grouped into tabs, with copy actions.
                if (v.properties.isNotEmpty()) {
                    var props by remember { mutableStateOf(false) }
                    TextButton(onClick = { props = true }, modifier = Modifier.padding(start = 28.dp)) {
                        Text("Properties (${v.properties.size})")
                    }
                    if (props) {
                        PropertiesScreen("${d.name}: ${v.indexRoots.joinToString(", ").ifEmpty { v.mountPoint }}", v.properties) { props = false }
                    }
                }
                v.disk?.let { disk ->
                    val total = disk.totalBytes
                    val free = disk.freeBytes
                    if (total != null && free != null && total > 0) {
                        val used = (total - free).toFloat() / total
                        LinearProgressIndicator(
                            progress = { used },
                            modifier = Modifier.fillMaxWidth().padding(start = 36.dp, top = 2.dp),
                            color = if (used >= 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "${size(free)} free of ${size(total)}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 36.dp),
                        )
                    }
                    disk.facts().takeIf { it.isNotEmpty() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 36.dp))
                    }
                    disk.smart().takeIf { it.isNotEmpty() }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (disk.health == "failing") MaterialTheme.colorScheme.error else Color.Unspecified,
                            modifier = Modifier.padding(start = 36.dp),
                        )
                    }
                    // "Details" shows every field with its label, serial number included.
                    var details by remember { mutableStateOf(false) }
                    TextButton(onClick = { details = true }, modifier = Modifier.padding(start = 28.dp)) { Text("Details") }
                    if (details) {
                        AlertDialog(
                            onDismissRequest = { details = false },
                            confirmButton = { TextButton(onClick = { details = false }) { Text("Close") } },
                            title = { Text(v.indexRoots.joinToString(", ").ifEmpty { v.mountPoint }) },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    for ((k, value) in disk.fields()) {
                                        Row {
                                            Text(k, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(120.dp))
                                            Text(value, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** "Online", "Syncing", "Sending files (53 Mbit/s)", "Offline". */
fun stateText(d: SourceDevice): String = when (d.state) {
    "sending" -> d.rateBps?.let { "Sending files (${bitrate(it)})" } ?: "Sending files"
    "syncing" -> "Syncing"
    "online" -> "Online"
    "standby" -> "Standby"
    else -> "Offline"
}

fun bitrate(bps: Long): String = when {
    bps >= 1_000_000_000 -> "%.1f Gbit/s".format(bps / 1e9)
    bps >= 1_000_000 -> "${bps / 1_000_000} Mbit/s"
    else -> "${maxOf(1, bps / 1_000)} kbit/s"
}
