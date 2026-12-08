package dev.findex.agent

import android.Manifest
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.findex_android.AgentException
import uniffi.findex_android.enroll

class MainActivity : ComponentActivity() {
    private var refresh by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Status changes come from the worker; refresh while visible.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) { refresh++; delay(2_000) }
            }
        }
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Tabs(refresh) }
            }
        }
    }

    @Composable
    private fun Tabs(tick: Int) {
        // Search first once this device is enrolled; until then only Sync makes sense.
        var tab by remember { mutableIntStateOf(if (Agent.enrolled(this)) 0 else 1) }
        Column(Modifier.safeDrawingPadding()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Search") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Sync") })
            }
            Column(Modifier.padding(16.dp)) {
                if (tab == 0) SearchScreen() else SyncScreen(tick)
            }
        }
    }

    @Composable
    private fun SyncScreen(tick: Int) {
        val ctx = this
        var enrolled by remember { mutableStateOf(Agent.enrolled(ctx)) }
        var code by remember { mutableStateOf("") }
        var message by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
            } else if (!Agent.canReadAll()) {
                Text("findex needs \"All files access\" to index your storage. Nothing leaves the phone except file names, sizes and dates.")
                Button(onClick = {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$packageName".toUri()),
                    )
                }) { Text("Grant access") }
            } else {
                Text("Indexing ${Agent.root()}. Syncs every 6 hours while the battery isn't low.")
                key(tick) { Text(Status.text(ctx)) }
                Button(onClick = { SyncWorker.syncNow(ctx); SyncWorker.schedule(ctx) }) { Text("Sync now") }
            }
            if (message.isNotEmpty()) Text(message)
        }
    }
}
