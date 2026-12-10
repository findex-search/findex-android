package dev.findex.agent

import android.app.DownloadManager
import android.content.Context
import androidx.core.net.toUri
import android.os.Environment
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Server-side sort orders, as in the Web UI's column headers. */
enum class SortKey(val param: String, val label: String) {
    NAME("name", "Name"),
    SIZE("size", "Size"),
    DATE("date_modified", "Date modified"),
}

data class SortState(val key: SortKey = SortKey.NAME, val descending: Boolean = false)

/** "Sort: Name ↑": tap to pick the order; picking the current one flips the direction. */
@Composable
fun SortButton(sort: SortState, onChange: (SortState) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Text("Sort: ${sort.key.label} ${if (sort.descending) "↓" else "↑"}")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        for (k in SortKey.entries) {
            DropdownMenuItem(
                text = { Text(k.label + if (k == sort.key) if (sort.descending) "  ↓" else "  ↑" else "") },
                onClick = {
                    open = false
                    // Size and date read best newest/largest first, names A to Z.
                    onChange(if (k == sort.key) sort.copy(descending = !sort.descending) else SortState(k, k != SortKey.NAME))
                },
            )
        }
    }
}

/** A Query fragment, quoted when it holds spaces or quotes ("" escapes a quote). */
private fun quoted(s: String): String = if (s.any { it.isWhitespace() || it == '"' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

/** An Index Root without the Windows `\\?\` prefix and trailing separators (but `C:\` stays). */
private fun plainRoot(root: String): String {
    val p = root.removePrefix("\\\\?\\")
    return if (Regex("^[A-Za-z]:\\\\$").matches(p) || p == "/") p else p.trimEnd('/', '\\')
}

/** The Query that limits results to a Device, and to one of its roots when given (as the Web UI). */
fun locationQuery(device: String, root: String? = null): String {
    val d = "device:${quoted(device)}"
    return if (root == null) d else "$d location:${quoted(plainRoot(root))}"
}

/** Devices and their Index Roots; picking one narrows the search to it. */
@Composable
fun LocationsDialog(base: String, token: String, current: String, pick: (String) -> Unit, close: () -> Unit) {
    var tree by remember { mutableStateOf<List<Pair<String, List<String>>>?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            val devices = withContext(Dispatchers.IO) { SearchApi.sources(base, token).second }
            tree = devices.map { d ->
                d.name to d.volumes.filter { !it.hidden }
                    .flatMap { v -> v.indexRoots.ifEmpty { listOf(v.mountPoint) } }
                    .filter { it.isNotEmpty() }.map(::plainRoot).sorted()
            }.sortedBy { it.first.lowercase() }
        } catch (e: IOException) {
            error = e.message ?: "Couldn't load locations"
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Locations") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item { LocationLine("All locations", current.isEmpty()) { pick("") } }
                items(tree.orEmpty()) { (device, roots) ->
                    val q = locationQuery(device)
                    LocationLine("🖥 $device", current == q) { pick(q) }
                    if (roots.size > 1) {
                        for (r in roots) {
                            val rq = locationQuery(device, r)
                            LocationLine("    💽 $r", current == rq) { pick(rq) }
                        }
                    }
                }
                if (error.isNotEmpty()) item { Text(error, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}

@Composable
private fun LocationLine(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
    )
}

/** What the search box understands; the same rows as the Web UI's help. */
private val HELP = listOf(
    "Operators" to listOf("a b" to "both (AND)", "a|b" to "either (OR)", "!a" to "not", "<a|b> c" to "grouping", "\"a b\"" to "literal text"),
    "Wildcards" to listOf("*.mp3" to "* any text, ** also across folders, ? one character; matches the whole name"),
    "Paths" to listOf("\\downloads\\" to "in a folder named downloads", "c:" to "on a drive", "path:report" to "match the full path"),
    "Filters" to listOf(
        "ext:jpg;png" to "extensions",
        "size:>1gb  size:10mb..50mb  size:huge" to "size, ranges and constants",
        "dm:today  dm:>2022  dm:lastweek" to "date modified",
        "file:  folder:" to "files or folders only",
        "name: stem: depth: len: root: count:5" to "name part, stem, parents, length, top level, limit",
        "child:*.jpg childcount:>10 empty: dupe:" to "folders by children, empty folders, repeated names",
        "device:phone  location:/storage" to "on a Device, under a folder",
        "audio: zip: doc: exe: image: video:" to "file type macros",
    ),
    "Modifiers" to listOf("case: whole: ww: regex: startwith: endwith: prefix: suffix:" to "put in front of a term; no… turns one off, ?case: for the whole search"),
)

@Composable
fun SyntaxHelpDialog(close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Search syntax") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("findex understands the Everything app's syntax.", style = MaterialTheme.typography.bodySmall)
                for ((section, rows) in HELP) {
                    Text(section, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    for ((what, means) in rows) {
                        Text(what, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Text(means, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text("Not yet: content:, media properties (artist: …), attrib:, date created.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}

/** Saves a File from any Device to this phone's Downloads (Android's download manager shows progress). */
fun downloadToDownloads(ctx: Context, base: String, token: String, h: Hit) {
    if (h.id.size != 3) return
    val (d, v, l) = h.id
    val req = DownloadManager.Request("$base/api/v1/entries/$d/$v/$l/content?download=1".toUri())
        .addRequestHeader("Authorization", "Bearer $token")
        .setTitle(h.name)
        .setDescription("From ${h.device}")
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, SearchApi.safeName(h.name))
    ctx.getSystemService(DownloadManager::class.java).enqueue(req)
    Toast.makeText(ctx, "Downloading ${h.name}", Toast.LENGTH_SHORT).show()
}
