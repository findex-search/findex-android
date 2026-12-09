package dev.findex.agent

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.findex_android.AgentException
import uniffi.findex_android.enroll

/** Enrollment, access level, what to sync, and the last result. [tick] refreshes live states. */
@Composable
fun SyncScreen(tick: Int) {
    val ctx = LocalContext.current
    var enrolled by remember { mutableStateOf(Agent.enrolled(ctx)) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Bumped when a choice changes so the lists below recompose.
    var edits by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!enrolled) {
            Text("Create a code on the server with `findex-server enroll`, then enter it here.")
            OutlinedTextField(code, { code = it }, label = { Text("Enrollment code") }, singleLine = true)
            Button(enabled = !busy && code.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    message = withContext(Dispatchers.IO) {
                        try {
                            enroll(Agent.stateDir(ctx).path, code)
                            "Enrolled"
                        } catch (e: AgentException) {
                            "Enrollment failed: ${e.message}"
                        }
                    }
                    enrolled = Agent.enrolled(ctx)
                    if (enrolled) SyncWorker.schedule(ctx)
                    busy = false
                }
            }) { Text("Enroll") }
        } else {
            key(tick, edits) {
                LevelPicker(onChange = { edits++ }, onMessage = { message = it })
                HorizontalDivider()
                TargetPicker(onChange = { edits++ })
                HorizontalDivider()
                Text(
                    "Syncs every ${Choices.intervalHours(ctx)} hours in the background (battery rules in Settings). " +
                        "Only names, sizes and dates leave the device.",
                )
                Text(Status.text(ctx))
            }
            val running = syncProgress()
            if (running != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(running)
            }
            Button(enabled = running == null, onClick = { SyncWorker.syncNow(ctx); SyncWorker.schedule(ctx) }) {
                Text(if (running == null) "Sync now" else "Syncing…")
            }
        }
        if (message.isNotEmpty()) Text(message)
    }
}

/** "Syncing <target> (2 of 3)…" while a sync run is going, else null. */
@Composable
private fun syncProgress(): String? {
    val ctx = LocalContext.current
    val flow = remember {
        WorkManager.getInstance(ctx).getWorkInfosFlow(WorkQuery.fromUniqueWorkNames(SyncWorker.NOW, SyncWorker.PERIODIC))
    }
    val infos by flow.collectAsState(initial = emptyList())
    val run = infos.firstOrNull { it.state == WorkInfo.State.RUNNING } ?: return null
    val label = run.progress.getString(SyncWorker.KEY_LABEL) ?: return "Starting sync…"
    val step = run.progress.getInt(SyncWorker.KEY_STEP, 1)
    val steps = run.progress.getInt(SyncWorker.KEY_STEPS, 1)
    return "Syncing $label ($step of $steps)…"
}

@Composable
private fun LevelPicker(onChange: () -> Unit, onMessage: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val chosen = Choices.level(ctx)
    Text("Access", style = MaterialTheme.typography.titleMedium)
    for (level in Level.entries.reversed()) {
        val state = Access.state(ctx, level)
        Row(
            Modifier.fillMaxWidth().selectable(selected = level == chosen, onClick = {
                Choices.setLevel(ctx, level)
                onChange()
            }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = level == chosen, onClick = null)
            Column(Modifier.weight(1f)) {
                Text(level.label)
                Text(level.reach + ". " + stateText(level, state), style = MaterialTheme.typography.bodySmall)
            }
            if (state == Access.State.NEEDS_GRANT) {
                OutlinedButton(onClick = {
                    when (level) {
                        Level.NORMAL -> ctx.startActivity(
                            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:${ctx.packageName}".toUri()),
                        )
                        Level.SHELL -> Access.requestShizuku()
                        Level.ROOT -> scope.launch {
                            val ok = withContext(Dispatchers.IO) { Access.checkRoot(ctx) }
                            onMessage(if (ok) "Root access granted" else "No root access (no su, or it was denied)")
                            onChange()
                        }
                    }
                }) { Text(if (level == Level.ROOT) "Check" else "Grant") }
            }
        }
    }
}

private fun stateText(level: Level, state: Access.State): String = when (state) {
    Access.State.READY -> "Ready."
    Access.State.NEEDS_GRANT -> when (level) {
        Level.NORMAL -> "Needs \"All files access\"."
        Level.SHELL -> "Shizuku is running; allow findex in it."
        Level.ROOT -> "Not checked yet; your root manager may ask."
    }
    Access.State.UNAVAILABLE -> "Start the Shizuku app (wireless debugging or adb) to use this."
}

@Composable
private fun TargetPicker(onChange: () -> Unit) {
    val ctx = LocalContext.current
    val level = Choices.level(ctx)
    Text("What to sync", style = MaterialTheme.typography.titleMedium)
    for ((path, label) in Choices.volumes(ctx)) {
        Toggle("$label ($path)", Choices.enabled(ctx, path), enabled = true) {
            Choices.setEnabled(ctx, path, it)
            onChange()
        }
    }
    Toggle("Apps' folders (Android/data, Android/obb)", Choices.enabled(ctx, Choices.APP_FOLDERS), level >= Level.SHELL) {
        Choices.setEnabled(ctx, Choices.APP_FOLDERS, it)
        onChange()
    }
    Toggle("Data partition (/data, app data)", Choices.enabled(ctx, Choices.DATA, default = false), level == Level.ROOT) {
        Choices.setEnabled(ctx, Choices.DATA, it)
        onChange()
    }
}

@Composable
private fun Toggle(text: String, on: Boolean, enabled: Boolean, set: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = on && enabled, enabled = enabled, onValueChange = set),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on && enabled, onCheckedChange = null, enabled = enabled)
        Text(
            text,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
