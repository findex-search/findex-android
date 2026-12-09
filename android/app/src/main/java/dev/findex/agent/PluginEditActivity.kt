package dev.findex.agent

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Tasker/Locale plugin action editor: pick Sync now, Stop sync or Search (with a query). */
class PluginEditActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val old = intent.getBundleExtra(Automation.EXTRA_BUNDLE)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    var action by remember { mutableStateOf(old?.getString(Automation.KEY_ACTION) ?: Automation.SYNC_NOW) }
                    var query by remember { mutableStateOf(old?.getString(Automation.EXTRA_QUERY).orEmpty()) }
                    Column(
                        Modifier.safeDrawingPadding().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("findex action", style = MaterialTheme.typography.titleLarge)
                        if (!Automation.enabled(this@PluginEditActivity)) {
                            Text(
                                "Automation is off: switch it on in findex → Settings → Automation, or this action does nothing.",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        for ((a, label) in listOf(
                            Automation.SYNC_NOW to "Sync now",
                            Automation.STOP_SYNC to "Stop sync",
                            Automation.SEARCH to "Search",
                        )) {
                            Row(
                                Modifier.fillMaxWidth().selectable(selected = action == a, onClick = { action = a }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = action == a, onClick = null)
                                Text(label)
                            }
                        }
                        if (action == Automation.SEARCH) {
                            OutlinedTextField(query, { query = it }, label = { Text("Query (Tasker %variables work)") }, singleLine = true)
                        }
                        Button(onClick = {
                            setResult(
                                Activity.RESULT_OK,
                                Intent()
                                    .putExtra(Automation.EXTRA_BUNDLE, Automation.bundle(action, query))
                                    .putExtra(Automation.EXTRA_BLURB, Automation.blurb(action, query)),
                            )
                            finish()
                        }) { Text("Save") }
                    }
                }
            }
        }
    }
}
