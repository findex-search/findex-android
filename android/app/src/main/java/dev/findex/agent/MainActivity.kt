package dev.findex.agent

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var refresh by mutableIntStateOf(0)

    /** Bumped when an automation app opens Search with a query, so the screen restarts with it. */
    private var searchRequest by mutableIntStateOf(0)

    private fun takeQuery(i: Intent?) {
        val q = i?.getStringExtra(Automation.EXTRA_QUERY) ?: return
        // Any app can start this activity: take a query from our own notification (it carries
        // this installation's token), or from a SEARCH intent when automation is allowed.
        val own = i.getStringExtra(Automation.EXTRA_TOKEN) == Automation.ownToken(this)
        if (!own && !(i.action == Automation.SEARCH && Automation.enabled(this))) return
        PendingQuery.set(q)
        searchRequest++
    }

    override fun onResume() {
        super.onResume()
        // Demo mode stays offline: no presence connection, check-in or push registration.
        if (Demo.on) return
        Presence.shown(this)
        CheckInWorker.schedule(this)
        Wake.register(this)
    }

    override fun onPause() {
        Presence.hidden()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeQuery(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Demo.takeIntent(intent)
        takeQuery(intent)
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
        var tab by remember { mutableIntStateOf(if (Demo.on || Agent.enrolled(this)) 0 else 2) }
        // An automation search switches to Search and restarts it with the handed-over query.
        androidx.compose.runtime.LaunchedEffect(searchRequest) { if (searchRequest > 0) tab = 0 }
        Column(Modifier.safeDrawingPadding()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Search") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Sources") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Sync") })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Settings") })
            }
            Column(Modifier.padding(16.dp)) {
                when (tab) {
                    0 -> androidx.compose.runtime.key(searchRequest) { SearchScreen() }
                    1 -> SourcesScreen()
                    2 -> SyncScreen(tick)
                    else -> SettingsScreen()
                }
            }
        }
    }
}
