package dev.findex.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** A saved search, shared with the Web UI and desktop app (`/api/v1/prefs/bookmarks`). */
data class Bookmark(val name: String, val query: String, val filter: String, val location: String)

/** A user-defined Filter (`/api/v1/prefs/filters`). */
data class UserFilter(val name: String, val search: String)

/** The built-in Filters, as in the Everything app. */
val BUILT_IN_FILTERS = listOf(
    "Everything" to "", "Audio" to "audio:", "Compressed" to "zip:", "Document" to "doc:",
    "Executable" to "exe:", "Folder" to "folder:", "Image" to "image:", "Video" to "video:",
)

object PrefsApi {
    private const val TIMEOUT_MS = 20_000

    private fun open(url: String, token: String) = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        setRequestProperty("Authorization", "Bearer $token")
    }

    private fun load(base: String, token: String, key: String): JSONArray {
        if (Demo.on) return JSONArray()
        val c = open("$base/api/v1/prefs/$key", token)
        try {
            if (c.responseCode == 401) throw Unauthorized()
            if (c.responseCode != 200) throw IOException("loading $key: HTTP ${c.responseCode}")
            return JSONArray(c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }

    private fun save(base: String, token: String, key: String, value: JSONArray) {
        if (Demo.on) return
        val c = open("$base/api/v1/prefs/$key", token)
        try {
            c.requestMethod = "PUT"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(value.toString().toByteArray()) }
            if (c.responseCode !in 200..299) throw IOException("saving $key: HTTP ${c.responseCode}")
        } finally {
            c.disconnect()
        }
    }

    private fun objects(a: JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    fun bookmarks(base: String, token: String): List<Bookmark> =
        objects(load(base, token, "bookmarks"))
            .map { Bookmark(it.optString("name"), it.optString("query"), it.optString("filter"), it.optString("location")) }
            .filter { it.name.isNotEmpty() }

    fun filters(base: String, token: String): List<UserFilter> =
        objects(load(base, token, "filters"))
            .map { UserFilter(it.optString("name"), it.optString("search")) }
            .filter { it.name.isNotEmpty() && it.search.isNotEmpty() }

    fun saveBookmarks(base: String, token: String, list: List<Bookmark>) = save(
        base, token, "bookmarks",
        JSONArray(list.map { JSONObject().put("name", it.name).put("query", it.query).put("filter", it.filter).put("location", it.location) }),
    )

    fun saveFilters(base: String, token: String, list: List<UserFilter>) = save(
        base, token, "filters",
        JSONArray(list.map { JSONObject().put("name", it.name).put("search", it.search) }),
    )
}

/** Filter chips: built-in, then the user's own (removed in the Bookmarks & filters dialog). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterBar(active: String, own: List<UserFilter>, pick: (String) -> Unit, manage: () -> Unit) {
    // Wraps onto more lines on narrow screens, so no filter hides off the edge.
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for ((label, prefix) in BUILT_IN_FILTERS) FilterChip(selected = active == prefix, onClick = { pick(prefix) }, label = { Text(label) })
        for (f in own) FilterChip(selected = active == f.search, onClick = { pick(f.search) }, label = { Text(f.name) })
        TextButton(onClick = manage) { Text("★ Bookmarks & filters") }
    }
}

/** Bookmarks to open or remove, the current search to save, and the user's Filters to add or remove. */
@Composable
fun PrefsDialog(
    bookmarks: List<Bookmark>,
    filters: List<UserFilter>,
    current: Bookmark,
    open: (Bookmark) -> Unit,
    setBookmarks: (List<Bookmark>) -> Unit,
    setFilters: (List<UserFilter>) -> Unit,
    close: () -> Unit,
) {
    var bookmarkName by remember { mutableStateOf(current.query) }
    var filterName by remember { mutableStateOf("") }
    var filterSearch by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Bookmarks & filters") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (b in bookmarks) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { open(b) }) { Text("★ ${b.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        TextButton(onClick = { setBookmarks(bookmarks - b) }) { Text("Remove") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(bookmarkName, { bookmarkName = it }, label = { Text("Bookmark this search") }, singleLine = true)
                    TextButton(enabled = bookmarkName.isNotBlank(), onClick = {
                        setBookmarks(bookmarks + current.copy(name = bookmarkName.trim()))
                        bookmarkName = ""
                    }) { Text("Save") }
                }
                HorizontalDivider()
                for (f in filters) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.name}: ${f.search}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { setFilters(filters - f) }) { Text("Remove") }
                    }
                }
                OutlinedTextField(filterName, { filterName = it }, label = { Text("New filter name") }, singleLine = true)
                OutlinedTextField(filterSearch, { filterSearch = it }, label = { Text("Search, e.g. ext:psd;ai") }, singleLine = true)
                TextButton(enabled = filterName.isNotBlank() && filterSearch.isNotBlank(), onClick = {
                    setFilters(filters + UserFilter(filterName.trim(), filterSearch.trim()))
                    filterName = ""
                    filterSearch = ""
                }) { Text("Add filter") }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
    )
}
