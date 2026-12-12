package dev.findex.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/**
 * Server settings (Modules), like the Web UI's Settings → Modules. The Server only lets a login
 * session manage Modules, never an API Token (tokens also travel over plaintext ETP), so this
 * asks for the admin password and keeps the session in memory only.
 */
object AdminApi {
    private const val TIMEOUT_MS = 20_000

    class Setting(
        val key: String,
        val label: String,
        val help: String,
        val type: String,
        val choices: List<Pair<String, String>>,
        val default: String,
        val group: String,
        /** null for secrets: write-only. */
        val value: String?,
    )

    class Module(
        val name: String,
        val version: String,
        val description: String,
        val enabled: Boolean,
        val permissions: List<String>,
        val unapproved: List<String>,
        val settings: List<Setting>,
    )

    private fun open(url: String, cookie: String?): HttpURLConnection =
        if (Demo.on) Demo.offline() else (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            if (cookie != null) setRequestProperty("Cookie", cookie)
        }

    private fun send(c: HttpURLConnection, method: String, body: String) {
        c.requestMethod = method
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toByteArray()) }
    }

    private fun fail(code: Int): Nothing = throw IOException(
        when (code) {
            401 -> "Wrong user name or password, or the login expired"
            403 -> "Only admins can manage server settings"
            else -> "Server answered HTTP $code"
        },
    )

    /** Logs in; returns the session cookie (`name=value`). */
    fun login(base: String, user: String, password: String): String {
        val c = open("$base/api/v1/login", null)
        try {
            send(c, "POST", JSONObject().put("user", user).put("password", password).toString())
            if (c.responseCode != 204) fail(c.responseCode)
            return c.getHeaderField("Set-Cookie")?.substringBefore(';') ?: throw IOException("No session from the Server")
        } finally {
            c.disconnect()
        }
    }

    fun modules(base: String, cookie: String): List<Module> {
        val c = open("$base/api/v1/modules", cookie)
        try {
            if (c.responseCode != 200) fail(c.responseCode)
            val list = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("modules")
            return (0 until list.length()).map { parse(list.getJSONObject(it)) }
        } finally {
            c.disconnect()
        }
    }

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

    private fun parse(o: JSONObject): Module {
        val s = o.optJSONArray("settings") ?: JSONArray()
        return Module(
            name = o.getString("name"),
            version = o.optString("version"),
            description = o.optString("description"),
            enabled = o.optBoolean("enabled"),
            permissions = strings(o.optJSONArray("permissions")),
            unapproved = strings(o.optJSONArray("unapproved")),
            settings = (0 until s.length()).map { i ->
                val x = s.getJSONObject(i)
                val kind = x.getJSONObject("kind")
                val ch = kind.optJSONArray("choices") ?: JSONArray()
                Setting(
                    key = x.getString("key"),
                    label = x.optString("label"),
                    help = x.optString("help"),
                    type = kind.optString("type"),
                    choices = (0 until ch.length()).map { ch.getJSONObject(it).let { c -> c.getString("value") to c.optString("label") } },
                    default = x.optString("default"),
                    group = x.optString("group"),
                    value = if (x.isNull("value")) null else x.getString("value"),
                )
            },
        )
    }

    private fun path(name: String) = URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    fun setEnabled(base: String, cookie: String, name: String, on: Boolean) {
        val c = open("$base/api/v1/modules/${path(name)}/${if (on) "enable" else "disable"}", cookie)
        try {
            send(c, "POST", "{}")
            if (c.responseCode !in 200..299) fail(c.responseCode)
        } finally {
            c.disconnect()
        }
    }

    /** Saves Settings; returns field errors by key (empty when saved). */
    fun save(base: String, cookie: String, name: String, values: Map<String, String>): Map<String, String> {
        val c = open("$base/api/v1/modules/${path(name)}/settings", cookie)
        try {
            send(c, "PUT", JSONObject(values).toString())
            if (c.responseCode == 422) {
                val e = JSONObject(c.errorStream.bufferedReader().readText()).getJSONArray("errors")
                return (0 until e.length()).associate { e.getJSONObject(it).let { x -> x.getString("key") to x.getString("message") } }
            }
            if (c.responseCode !in 200..299) fail(c.responseCode)
            return emptyMap()
        } finally {
            c.disconnect()
        }
    }
}

/** The "Server settings" section: admin login, then each Module with its switch and Settings. */
@Composable
fun ServerSettingsSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val base = SearchApi.baseUrl(ctx)
    var cookie by remember { mutableStateOf<String?>(null) }
    var modules by remember { mutableStateOf<List<AdminApi.Module>?>(null) }
    var error by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun reload(c: String) = scope.launch {
        modules = try {
            withContext(Dispatchers.IO) { AdminApi.modules(base ?: return@withContext null, c) }
        } catch (e: IOException) {
            error = e.message ?: "failed"
            null
        }
    }

    Text("Server settings", style = MaterialTheme.typography.titleMedium)
    if (base == null) {
        Text("Not enrolled.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val c = cookie
    if (c == null) {
        Text(
            "Modules (Everything app endpoint, MCP) can be managed by admins. Log in with your password: " +
                "the session is kept only while the app runs.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(user, { user = it }, label = { Text("User") }, singleLine = true)
        OutlinedTextField(
            password, { password = it }, label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(enabled = !busy && user.isNotBlank() && password.isNotEmpty(), onClick = {
            busy = true
            error = ""
            scope.launch {
                try {
                    val got = withContext(Dispatchers.IO) { AdminApi.login(base, user.trim(), password) }
                    password = ""
                    cookie = got
                    reload(got)
                } catch (e: IOException) {
                    error = e.message ?: "failed"
                } finally {
                    busy = false
                }
            }
        }) { Text("Log in as admin") }
    } else {
        val list = modules
        when {
            list == null && error.isEmpty() -> Text("Loading…")
            list != null && list.isEmpty() -> Text(
                "No Modules installed. Copy a .wasm file into the data folder's modules folder and restart the server.",
                style = MaterialTheme.typography.bodySmall,
            )
            list != null -> for (m in list) ModuleCard(base, c, m, onChanged = { reload(c) }, onError = { error = it })
        }
        OutlinedButton(onClick = { cookie = null; modules = null; error = "" }) { Text("Log out of server settings") }
    }
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun ModuleCard(base: String, cookie: String, m: AdminApi.Module, onChanged: () -> Unit, onError: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val values = remember(m) { mutableStateMapOf<String, String>().apply { m.settings.forEach { put(it.key, it.value ?: if (it.type == "secret") "" else it.default) } } }
    val fieldErrors = remember(m) { mutableStateMapOf<String, String>() }
    var result by remember(m) { mutableStateOf("") }

    fun setEnabled(on: Boolean) = scope.launch {
        try {
            withContext(Dispatchers.IO) { AdminApi.setEnabled(base, cookie, m.name, on) }
            onChanged()
        } catch (e: IOException) {
            onError(e.message ?: "failed")
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${m.name} ${m.version}", style = MaterialTheme.typography.titleSmall)
                Switch(checked = m.enabled, onCheckedChange = { on -> if (on) confirm = true else setEnabled(false) })
            }
            if (m.description.isNotEmpty()) Text(m.description, style = MaterialTheme.typography.bodySmall)
            Text(
                (if (m.unapproved.isNotEmpty()) "Asks for (needs your approval): " else "Permissions: ") + m.permissions.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
            )
            var group = ""
            for (s in m.settings) {
                if (s.group != group) {
                    group = s.group
                    Text(group, style = MaterialTheme.typography.labelLarge)
                }
                SettingField(s, values[s.key] ?: "") { values[s.key] = it }
                if (s.help.isNotEmpty()) Text(s.help, style = MaterialTheme.typography.bodySmall)
                fieldErrors[s.key]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (m.settings.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {
                        // Empty secrets mean "keep the stored one".
                        val send = values.filter { (k, v) -> !(m.settings.first { it.key == k }.type == "secret" && v.isEmpty()) }
                        scope.launch {
                            try {
                                val errs = withContext(Dispatchers.IO) { AdminApi.save(base, cookie, m.name, send) }
                                fieldErrors.clear()
                                fieldErrors.putAll(errs)
                                result = if (errs.isEmpty()) "Saved." else "Not saved: see the fields above."
                            } catch (e: IOException) {
                                onError(e.message ?: "failed")
                            }
                        }
                    }) { Text("Save settings") }
                    Text(result, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Enable ${m.name}?") },
            text = { Text("Allow ${m.name} to:\n\n" + m.permissions.joinToString("\n") { "• $it" }) },
            confirmButton = { TextButton(onClick = { confirm = false; setEnabled(true) }) { Text("Approve and enable") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SettingField(s: AdminApi.Setting, value: String, set: (String) -> Unit) {
    when (s.type) {
        "boolean" -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(s.label)
            Switch(checked = value == "true", onCheckedChange = { set(it.toString()) })
        }
        "choice" -> {
            var open by remember { mutableStateOf(false) }
            Column {
                Text(s.label)
                OutlinedButton(onClick = { open = true }) { Text(s.choices.firstOrNull { it.first == value }?.second ?: value) }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    for ((v, label) in s.choices) DropdownMenuItem(text = { Text(label) }, onClick = { set(v); open = false })
                }
            }
        }
        else -> OutlinedTextField(
            value, set,
            label = { Text(s.label) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = s.key != "folders",
            placeholder = if (s.type == "secret") ({ Text("unchanged") }) else null,
            visualTransformation = if (s.type == "secret") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = if (s.type == "integer") KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        )
    }
}
