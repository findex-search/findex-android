package dev.findex.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private fun copy(ctx: Context, text: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("properties", text))
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

/**
 * A Volume's Properties, full screen: one tab per key-prefix group (Partition, Disk, SMART, …).
 * Long-press a row to copy it; Copy all / Copy raw all copy the whole Volume.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PropertiesScreen(title: String, props: Map<String, PropValue>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val groups = remember(props) { VolumeProps.groups(props) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { copy(ctx, VolumeProps.allText(groups)) }, enabled = groups.isNotEmpty()) { Text("Copy all") }
                    TextButton(onClick = { copy(ctx, VolumeProps.rawAllText(groups)) }, enabled = groups.isNotEmpty()) { Text("Copy raw all") }
                    Box(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("Close") }
                }
                if (groups.isEmpty()) {
                    Text("This Volume's Agent reported no properties.", style = MaterialTheme.typography.bodyMedium)
                    return@Column
                }
                val selected = tab.coerceIn(0, groups.size - 1)
                PrimaryScrollableTabRow(selectedTabIndex = selected, edgePadding = 0.dp) {
                    groups.forEachIndexed { i, g ->
                        Tab(selected = i == selected, onClick = { tab = i }, text = { Text("${g.title} (${g.rows.size})") })
                    }
                }
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(groups[selected].rows, key = { it.key }) { r ->
                        PropRowItem(r) { copy(ctx, it) }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PropRowItem(r: PropRow, copy: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = { menu = true }).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(r.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.45f))
            Text(r.value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.55f))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Copy") }, onClick = { menu = false; copy(r.line) })
            DropdownMenuItem(text = { Text("Copy value") }, onClick = { menu = false; copy(r.value) })
            DropdownMenuItem(text = { Text("Copy raw") }, onClick = { menu = false; copy(r.rawLine) })
        }
    }
}
