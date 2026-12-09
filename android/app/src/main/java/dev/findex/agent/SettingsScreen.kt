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
            Text(
                "After unplugging, a running sync may go on until the battery drops ${s.hysteresis} points below the unplug level.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SwitchRow("Minimum battery level", s.minEnabled) { save(s.copy(minEnabled = it)) }
        if (s.minEnabled) {
            Text("Pause below ${s.minLevel} %, resume at ${s.minLevel + s.hysteresis} %")
            Slider(
                value = s.minLevel.toFloat(),
                onValueChange = { save(s.copy(minLevel = it.roundToInt())) },
                valueRange = 5f..90f,
                steps = 16,
            )
        }
        if (s.onlyCharging || s.minEnabled) {
            Text("Hysteresis: ${s.hysteresis} points")
            Slider(
                value = s.hysteresis.toFloat(),
                onValueChange = { save(s.copy(hysteresis = it.roundToInt())) },
                valueRange = 0f..20f,
                steps = 19,
            )
        }
        BatteryPolicy.battery(ctx)?.let {
            Text("Now: ${it.level} %${if (it.charging) ", charging" else ""}", style = MaterialTheme.typography.bodySmall)
        }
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
