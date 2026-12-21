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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.Role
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

private val tabs = listOf("Home", "Schedules", "Apps", "Stats", "Settings")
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
fun Ui.Theme(body: @Composable () -> Unit) {
    val appearance by store.appearance.collectAsState("System" to true)
    buzz = appearance.second
    val dark = when (appearance.first) {
        "Dark" -> true
        "Light" -> false
        else -> isSystemInDarkTheme()
    }
    val colors = if (Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(host) else dynamicLightColorScheme(host)
    } else if (dark) {
        darkColorScheme()
    } else {
        lightColorScheme()
    }
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize()) { body() }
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
                Column {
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
    val icons = listOf(Icons.Default.Home, Icons.Default.DateRange, Icons.Default.List, Icons.Default.Star, Icons.Default.Settings)
    val labels = listOf(t(R.string.home), t(R.string.schedules), t(R.string.apps), t(R.string.stats), t(R.string.settings))
    val latest = rememberUpdatedState(f)
    Scaffold(bottomBar = {
        if (f.s.onboard) {
            val entry by nav.currentBackStackEntryAsState()
            val target = entry?.destination?.route ?: "Home"
            NavigationBar {
                tabs.forEachIndexed { i, p ->
                    val selected = target == p
                    Column(
                        Modifier.weight(1f).heightIn(min = 80.dp).selectable(selected, role = Role.Tab) { go(p) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        val indicator = if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, CircleShape) else Modifier
                        Box(Modifier.size(64.dp, 32.dp).then(indicator), contentAlignment = Alignment.Center) {
                            Icon(
                                icons[i],
                                if (selected) null else labels[i],
                                tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (selected) Text(labels[i], style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding)) {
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
                                Page { Action(t(R.string.unlock)) { authenticate() } }
                            } else {
                                when (page) {
                                    "Home" -> Home(f)
                                    "Schedules" -> Schedules(f)
                                    "Apps" -> Apps(f)
                                    "Settings" -> SettingsPage(f)
                                    "Health" -> Health(f)
                                    "Owner" -> Owner(f)
                                    "Stop" -> Page {
                                        Action(t(R.string.stop)) {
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Title(t(R.string.digest)) }
        if (alerts.isEmpty()) item { Text(t(R.string.empty)) }
        items(alerts, key = { it.id }) { e ->
            Panel {
                Text(e.pkg, style = MaterialTheme.typography.titleSmall)
                Text(e.detail)
                Text(e.time.local(f.zone).toLocalDate().toString() + " · " + e.time.hm(f.zone))
            }
        }
    }
}
