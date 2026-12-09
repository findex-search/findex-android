package dev.findex.agent

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date

private const val PAGE = 100
private const val DEBOUNCE_MS = 250L

@Composable
fun SearchScreen() {
    val ctx = LocalContext.current
    val base = remember { SearchApi.baseUrl(ctx) }
    var token by remember { mutableStateOf(TokenStore.load(ctx)) }
    when {
        base == null -> Text("Enroll this device on the Sync tab first; search uses the same server.")
        token == null -> LoginForm(base) { token = it }
        else -> Results(base, token!!) { TokenStore.clear(ctx); token = null }
    }
}

@Composable
private fun LoginForm(base: String, onToken: (String) -> Unit) {
    val ctx = LocalContext.current
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Log in to search. The app keeps an API token, never your password.")
        OutlinedTextField(user, { user = it }, label = { Text("User") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            password, { password = it }, label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(enabled = !busy && user.isNotBlank() && password.isNotEmpty(), onClick = {
            busy = true
            scope.launch {
                try {
                    val t = withContext(Dispatchers.IO) {
                        SearchApi.issueToken(base, user.trim(), password, "Android ${Build.MODEL}")
                    }
                    TokenStore.save(ctx, t)
                    password = ""
                    onToken(t)
                } catch (e: IOException) {
                    error = e.message ?: "Login failed"
                }
                busy = false
            }
        }) { Text("Log in") }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Results(base: String, token: String, onLoggedOut: () -> Unit) {
    var query by remember { mutableStateOf(PendingQuery.take() ?: "") }
    var hits by remember { mutableStateOf(emptyList<Hit>()) }
    var total by remember { mutableStateOf(0L) }
    var status by remember { mutableStateOf("") }
    var loadingMore by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Hit?>(null) }

    suspend fun fetch(offset: Int): Page? = try {
        withContext(Dispatchers.IO) { SearchApi.search(base, token, query, offset, PAGE) }
    } catch (e: Unauthorized) {
        onLoggedOut(); null
    } catch (e: IOException) {
        status = e.message ?: "Search failed"; null
    }

    LaunchedEffect(query) {
        if (query.isBlank()) { hits = emptyList(); total = 0; status = ""; return@LaunchedEffect }
        delay(DEBOUNCE_MS)
        val started = System.nanoTime()
        fetch(0)?.let {
            hits = it.hits; total = it.total
            status = "${it.total} results · ${(System.nanoTime() - started) / 1_000_000} ms"
        }
    }

    Column {
        OutlinedTextField(
            query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search files and folders on all your devices") },
        )
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(status, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onLoggedOut) { Text("Log out") }
        }
        LazyColumn {
            itemsIndexed(hits) { i, h ->
                HitRow(h) { selected = h }
                HorizontalDivider()
                if (i == hits.lastIndex && hits.size < total && !loadingMore) {
                    LaunchedEffect(hits.size) {
                        loadingMore = true
                        fetch(hits.size)?.let { hits = hits + it.hits }
                        loadingMore = false
                    }
                }
            }
        }
    }
    selected?.let { h -> HitDialog(h) { selected = null } }
}

@Composable
private fun HitRow(h: Hit, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val alpha = if (h.online) 1f else 0.55f
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(
            (if (h.folder) "📁 " else "") + h.name,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
        )
        Text(
            h.parentPath, style = MaterialTheme.typography.bodySmall, maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
        )
        Text(details(ctx, h), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
    }
}

private fun details(ctx: Context, h: Hit): String = listOfNotNull(
    h.device + if (h.online) "" else " (offline)",
    h.size?.takeIf { !h.folder }?.let { Formatter.formatShortFileSize(ctx, it) },
    h.modifiedNs?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it / 1_000_000)) },
).joinToString(" · ")

@Composable
private fun HitDialog(h: Hit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val local = File(h.path).takeIf { !h.folder && it.isFile && it.canRead() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(h.name) },
        text = { Text("${h.path}\n\n${details(ctx, h)}") },
        confirmButton = {
            if (local != null) {
                TextButton(onClick = { openLocal(ctx, local); onDismiss() }) { Text("Open") }
            } else {
                TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("path", h.path))
                    onDismiss()
                }) { Text("Copy path") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Opens a file on this device in the app the user picks. */
private fun openLocal(ctx: Context, file: File) {
    val uri = try {
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    } catch (e: IllegalArgumentException) {
        // A folder FileProvider doesn't share (outside /storage): say so instead of crashing.
        Toast.makeText(ctx, "Can't open files from ${file.parent}: ${e.message}", Toast.LENGTH_LONG).show()
        return
    }
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        ctx.startActivity(Intent.createChooser(intent, file.name))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show()
    }
}
