package dev.findex.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** App settings: background sync rules (Android), account, and where server settings live. */
@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    var s by remember { mutableStateOf(BatteryPolicy.settings(ctx)) }
    var hours by remember { mutableIntStateOf(Choices.intervalHours(ctx)) }
    val save = { next: BatteryPolicy.Settings ->
        s = next
        BatteryPolicy.save(ctx, next)
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Background sync (Android)", style = MaterialTheme.typography.titleMedium)
        Text("Sync now always runs. These rules apply to the automatic syncs; when both are on, both must allow a sync.", style = MaterialTheme.typography.bodySmall)
        Text("Every")
        for (h in listOf(1, 3, 6, 12, 24)) {
            Row(
                Modifier.fillMaxWidth().selectable(selected = hours == h, onClick = {
                    hours = h
                    Choices.setIntervalHours(ctx, h)
                    SyncWorker.schedule(ctx, replace = true)
                }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = hours == h, onClick = null)
                Text(if (h == 1) "hour" else "$h hours")
            }
        }
        HorizontalDivider()
        SwitchRow("Only while charging", s.onlyCharging) { save(s.copy(onlyCharging = it)) }
        if (s.onlyCharging) {
            Text("Start after charging for ${s.plugDelayMin} min")
            Slider(
                value = s.plugDelayMin.toFloat(),
                onValueChange = { save(s.copy(plugDelayMin = it.roundToInt())) },
                valueRange = 0f..30f,
                steps = 29,
            )
            Text("Stop after unplugged for ${s.unplugGraceMin} min")
            Slider(
                value = s.unplugGraceMin.toFloat(),
                onValueChange = { save(s.copy(unplugGraceMin = it.roundToInt())) },
                valueRange = 0f..30f,
                steps = 29,
            )
            Text(
                "Quick replugging or switching power banks doesn't start or stop a sync.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SwitchRow("Minimum battery level", s.minEnabled) { save(s.copy(minEnabled = it)) }
        if (s.minEnabled) {
            Text("Pause below ${s.minLevel} %")
            Slider(
                value = s.minLevel.toFloat(),
                onValueChange = { save(s.copy(minLevel = it.roundToInt())) },
                valueRange = 5f..90f,
                steps = 16,
            )
            Text("Resume at ${s.minLevel + s.resumeMargin} % (${s.resumeMargin} points above)")
            Slider(
                value = s.resumeMargin.toFloat(),
                onValueChange = { save(s.copy(resumeMargin = it.roundToInt())) },
                valueRange = 0f..20f,
                steps = 19,
            )
        }
        BatteryPolicy.battery(ctx)?.let {
            Text("Now: ${it.level} %${if (it.charging) ", charging" else ""}", style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
        Text("Connection", style = MaterialTheme.typography.titleMedium)
        var checkIn by remember { mutableStateOf(CheckInWorker.enabled(ctx)) }
        SwitchRow("Check in every 15 minutes", checkIn) {
            checkIn = it
            CheckInWorker.setEnabled(ctx, it)
        }
        Text(
            "A tiny connection, no scan, so your other devices see this one as Standby (reachable) " +
                "instead of Offline. Off: online only while the app is open or syncing.",
            style = MaterialTheme.typography.bodySmall,
        )
        var serve by remember { mutableStateOf(Wake.serveFiles(ctx)) }
        SwitchRow("Let my other devices open files from this phone", serve) {
            serve = it
            Wake.setServeFiles(ctx, it)
        }
        Text(
            "While connected, your other devices can open and preview files and see thumbnails from " +
                "this phone. Your keys and app data are never sent.",
            style = MaterialTheme.typography.bodySmall,
        )
        var wake by remember { mutableStateOf(Wake.enabled(ctx)) }
        SwitchRow("Wake on demand (UnifiedPush)", wake) {
            wake = it
            Wake.setEnabled(ctx, it)
        }
        Text(
            when {
                !wake -> "Off: files on this phone open only while the app is open or syncing."
                Wake.distributor(ctx) == null ->
                    "No UnifiedPush app found: install ntfy (pointed at your ntfy server) to wake this phone when a file is wanted."
                Wake.endpoint(ctx).isNullOrEmpty() -> "Registering with ${Wake.distributor(ctx)}…"
                else -> "Ready through ${Wake.distributor(ctx)}: opening a file from this phone wakes it within seconds."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        HorizontalDivider()
        Text("Automation", style = MaterialTheme.typography.titleMedium)
        var automation by remember { mutableStateOf(Automation.enabled(ctx)) }
        SwitchRow("Allow automation apps", automation) {
            automation = it
            Automation.setEnabled(ctx, it)
        }
        Text(
            "Lets Tasker, MacroDroid and similar apps start or stop a sync and open a search, as a Tasker " +
                "plugin (Plugin → findex) or with the intents dev.findex.agent.action.SYNC_NOW, STOP_SYNC and " +
                "SEARCH (extra \"query\"). Any app on this phone can send these while it's on.",
            style = MaterialTheme.typography.bodySmall,
        )
        HorizontalDivider()
        Text("Account", style = MaterialTheme.typography.titleMedium)
        Text("Server: ${SearchApi.baseUrl(ctx) ?: "not enrolled"}")
        var loggedIn by remember { mutableStateOf(TokenStore.load(ctx) != null) }
        if (loggedIn) {
            OutlinedButton(onClick = {
                TokenStore.clear(ctx)
                loggedIn = false
            }) { Text("Log out of search") }
        } else {
            Text("Not logged in: use the Search tab.", style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
        Text("Server settings", style = MaterialTheme.typography.titleMedium)
        Text(
            "Modules (Everything app endpoint, MCP) are managed by admins in the web UI: Settings → Modules.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun SwitchRow(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Switch(checked = on, onCheckedChange = set)
    }
}
