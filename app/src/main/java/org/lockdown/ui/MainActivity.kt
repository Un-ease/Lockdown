@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.app.KeyguardManager
import android.content.Intent
import android.os.*
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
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
        ui.route = intent.getStringExtra("page") ?: "Home"
        when (intent.action) {
            "org.lockdown.STATS" -> ui.route = "Stats"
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
            if (engine.reconcile().s.onboard) {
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
    val pages = listOf("Home", "Schedules", "Apps", "Stats", "Settings")
    val icons = listOf(Icons.Default.Home, Icons.Default.DateRange, Icons.Default.List, Icons.Default.Star, Icons.Default.Settings)
    val labels = listOf(t(R.string.home), t(R.string.schedules), t(R.string.apps), t(R.string.stats), t(R.string.settings))
    val routes = pages + listOf("Health", "Owner", "Digest", "Stop")
    val target = route.takeIf { it in routes } ?: "Home"
    Scaffold(bottomBar = {
        if (f.s.onboard) {
            NavigationBar {
                pages.forEachIndexed { i, p ->
                    NavigationBarItem(
                        target == p,
                        { go(p) },
                        { Icon(icons[i], labels[i]) },
                        label = { Text(labels[i]) },
                        alwaysShowLabel = false
                    )
                }
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding)) {
            if (!f.s.onboard) {
                Onboarding(f)
            } else {
                NavHost(nav, "Home") {
                    routes.forEach { page ->
                        composable(page) {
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
                LaunchedEffect(target) {
                    if (nav.currentDestination?.route != target) {
                        nav.navigate(target) {
                            popUpTo("Home")
                            launchSingleTop = true
                        }
                    }
                }
            }
            BackHandler(target != "Home") { go("Home") }
        }
    }
    Dialogs(f)
}

@Composable
fun Ui.Digest(f: Frame) {
    val events by store.dao.events().collectAsState(emptyList())
    val alerts = events.filter { it.kind == "digest" }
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
