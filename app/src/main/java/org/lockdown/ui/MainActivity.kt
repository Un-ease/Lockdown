@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.app.KeyguardManager
import android.content.Intent
import android.os.*
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.navigation.compose.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

internal val tabs = listOf("Home", "Schedules", "Apps", "Stats", "Settings")
private val routes = tabs + listOf("Health", "Owner", "Digest", "Stop")

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var engine: EnforcementCoordinator
    private lateinit var ui: Ui
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        ui = Ui(this, engine)
        if (state == null) receive(intent)
        setContent { ui.Root() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        val page = if (intent.action == "org.lockdown.STATS") "Stats" else intent.getStringExtra("page")
        ui.go(page?.takeIf { it in routes } ?: "Home", feedback = false)
        when (intent.action) {
            "org.lockdown.FOCUS25", "org.lockdown.FOCUS60" -> {
                val minutes = if (intent.action.orEmpty().endsWith("25")) 25 else 60
                ui.runTask { if (engine.store.get().onboard) engine.focus(minutes) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ui.revision++
        ui.runTask {
            if (engine.reconcile().s.onboard && !Watch.running) {
                withContext(Dispatchers.Main) {
                    startForegroundService(Intent(this@MainActivity, Watch::class.java))
                }
            }
        }
    }

    override fun onStop() {
        ui.unlock = false
        super.onStop()
    }
}

@Composable
fun Ui.Root() = Theme {
    val state by engine.frame.collectAsState()
    val f = state
    if (f == null) {
        var retry by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(5000)
            retry = true
        }
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            if (retry) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(t(R.string.failed))
                    Action(t(R.string.retry)) { engine.sync() }
                }
            } else {
                CircularProgressIndicator()
            }
        }
        return@Theme
    }
    val nav = rememberNavController()
    val icons = listOf(
        rememberVectorPainter(Icons.Default.Home),
        rememberVectorPainter(Icons.Default.DateRange),
        painterResource(R.drawable.ic_apps),
        painterResource(R.drawable.ic_stats),
        rememberVectorPainter(Icons.Default.Settings)
    )
    val labels = listOf(t(R.string.home), t(R.string.schedules), t(R.string.apps), t(R.string.stats), t(R.string.settings))
    val latest = rememberUpdatedState(f)
    val entry by nav.currentBackStackEntryAsState()
    val target = entry?.destination?.route ?: "Home"
    Scaffold(topBar = {
        if (f.s.onboard && target !in tabs) {
            TextButton({ nav.navigateUp() }, Modifier.statusBarsPadding()) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(t(R.string.back))
            }
        }
    }, bottomBar = {
        if (f.s.onboard && target in tabs && !(target == "Schedules" && editing != null)) {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                tabs.forEachIndexed { i, p ->
                    NavigationBarItem(
                        selected = target == p,
                        onClick = { go(p) },
                        modifier = Modifier.semantics { contentDescription = labels[i] },
                        icon = { Icon(icons[i], null) },
                        label = {
                            val label = if (p == "Schedules") t(R.string.plan) else labels[i]
                            Text(label, Modifier.clearAndSetSemantics {}, maxLines = 1)
                        }
                    )
                }
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (!f.s.onboard) {
                Onboarding(f)
            } else {
                NavHost(
                    nav,
                    "Home",
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None }
                ) {
                    routes.forEach { page ->
                        composable(page) {
                            val f = latest.value
                            val gated = page in listOf("Settings", "Apps", "Schedules", "Owner", "Digest") && f.options.appGate &&
                                host.getSystemService(KeyguardManager::class.java).isDeviceSecure && !unlock
                            if (gated) {
                                Page {
                                    Title(t(R.string.gate_locked))
                                    Primary(t(R.string.unlock)) { authenticate() }
                                }
                            } else {
                                when (page) {
                                    "Home" -> Home(f)
                                    "Schedules" -> Schedules(f)
                                    "Apps" -> Apps(f)
                                    "Settings" -> SettingsPage(f)
                                    "Health" -> Health(f)
                                    "Owner" -> Owner(f)
                                    "Stop" -> Page {
                                        Title(t(R.string.focus_session))
                                        Note(host.status(f))
                                        Primary(t(R.string.stop), f.s.sessions.isNotEmpty() && f.s.sessions.none { it.locked }) {
                                            stop(f)
                                            go("Home")
                                        }
                                    }
                                    "Stats" -> Insights(f)
                                    else -> Digest(f)
                                }
                            }
                        }
                    }
                }
            }
            if (f.s.onboard) {
                DisposableEffect(nav) {
                    attach(nav)
                    onDispose { navigator = null }
                }
            }
        }
    }
    Dialogs(f)
}

@Composable
fun Ui.Digest(f: Frame) {
    val alerts by remember(store) { store.dao.byKind("digest") }.collectAsState(emptyList())
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Title(t(R.string.digest)) }
        if (alerts.isEmpty()) item { Note(t(R.string.empty)) }
        items(alerts, key = { it.id }) { e ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AppIcon(e.pkg, 36)
                Column(Modifier.weight(1f)) {
                    Text(e.detail.ifBlank { appName(e.pkg) })
                    Text(
                        appName(e.pkg) + " · " + host.moment(e.time, f.now, f.zone),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
