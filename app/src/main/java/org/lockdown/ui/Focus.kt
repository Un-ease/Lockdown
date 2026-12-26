@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.content.Intent
import android.os.Bundle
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

@Composable
fun Ui.Home(f: Frame) = Page {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.primary)
        Text(t(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
    StatusRing(f)
    val needsAttention by engine.needsAttention.collectAsState()
    val connected by Guard.connectionState.collectAsState()
    if (!connected || needsAttention) {
        Surface(onClick = { go("Health") }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Info, null, Modifier.size(20.dp))
                Text(
                    t(if (connected) R.string.missing else R.string.disconnected),
                    Modifier.padding(horizontal = 10.dp).weight(1f),
                    style = MaterialTheme.typography.labelLarge
                )
                Text(t(R.string.health), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
        }
    }
    SessionActions()
    TextButton({ go("Digest") }, Modifier.align(Alignment.CenterHorizontally)) {
        Icon(Icons.Default.Notifications, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(t(R.string.digest))
    }
}

@Composable
private fun Ui.StatusRing(f: Frame) {
    val night = f.on || MaterialTheme.colorScheme.surface.luminance() < .4f
    val sky = remember(night, f.on) {
        Brush.verticalGradient(
            when {
                f.on -> listOf(Color(0xFF112A42), Color(0xFF485982))
                night -> listOf(Color(0xFF173C40), Color(0xFF3E716D))
                else -> listOf(Color(0xFFFFF3D9), Color(0xFFFFD6A6))
            }
        )
    }
    val ink = if (night) Color(0xFFF6FAFF) else Color(0xFF193F3A)
    val now = if (f.until == null) f.now else time(f)
    val since = remember(f.until, f.on) { f.s.activeSince ?: f.now }
    val progress = f.until?.let { (it - now).toFloat() / (it - since).coerceAtLeast(1) }
    Surface(shape = MaterialTheme.shapes.extraLarge, contentColor = ink) {
        Column(Modifier.fillMaxWidth().background(sky)) {
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 22.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (f.until == null) t(R.string.clear_day) else host.status(f), style = MaterialTheme.typography.titleMedium)
                Text(
                    f.until?.let { remaining(it - now) } ?: t(R.string.free_now),
                    style = if (f.until == null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold
                )
                val names = if (f.on) {
                    f.active.filterNot { it.rule.id.startsWith("focus:") }.joinToString { it.rule.name }
                } else {
                    f.windows.firstOrNull()?.rule?.name.orEmpty()
                }
                if (names.isNotBlank()) Text(names, style = MaterialTheme.typography.bodyMedium)
                f.windows.firstOrNull { it.start > (if (f.on) f.until!! else f.now) }?.let {
                    Text(t(R.string.tile_next, it.start.local(f.zone).toLocalDate().toString() + " " + it.start.hm(f.zone)))
                }
            }
            Horizon(night, progress)
        }
    }
    if (f.on || f.s.sessions.isNotEmpty()) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (f.s.sessions.isNotEmpty()) {
                FilledTonalButton(
                    { stop(f) },
                    Modifier.weight(1f).widthIn(min = 136.dp).heightIn(min = 58.dp),
                    enabled = f.s.sessions.none { it.locked },
                    shape = MaterialTheme.shapes.large
                ) { Text(t(R.string.stop), textAlign = TextAlign.Center) }
            }
            if (f.on) {
                OutlinedButton(
                    { pass = "" },
                    Modifier.weight(1f).widthIn(min = 136.dp).heightIn(min = 58.dp),
                    shape = MaterialTheme.shapes.large
                ) { Text(t(R.string.emergency), textAlign = TextAlign.Center) }
            }
        }
    }
}

@Composable
private fun Ui.SessionActions() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t(R.string.focus_now), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        var locked by remember { mutableStateOf(false) }
        Toggle(t(R.string.commit), locked) { locked = it }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in listOf(25, 60, 120)) {
                Button(
                    { runTask { engine.focus(m, locked = locked) } },
                    Modifier.weight(1f).widthIn(min = 78.dp).heightIn(min = 58.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = if (m == 25) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                    contentPadding = PaddingValues(10.dp)
                ) { Text(t(R.string.minutes, m), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
            }
        }
        var custom by remember { mutableStateOf(false) }
        TextButton({ custom = !custom }, Modifier.fillMaxWidth()) {
            Text(t(R.string.custom), Modifier.weight(1f))
            Icon(if (custom) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
        if (custom) {
            var work by remember { mutableStateOf("25") }
            var rest by remember { mutableStateOf("5") }
            var cycles by remember { mutableStateOf("4") }
            Field(t(R.string.work), work) { work = it }
            Field(t(R.string.rest), rest) { rest = it }
            Field(t(R.string.cycles), cycles) { cycles = it }
            Action(t(R.string.start), work.toIntOrNull() in 1..1440 && rest.toIntOrNull() in 0..120 && cycles.toIntOrNull() in 1..24) {
                runTask { engine.focus(work.toInt(), rest.toInt(), cycles.toInt(), locked) }
            }
        }
    }
}

@Composable
fun Ui.Dialogs(f: Frame) {
    prompt?.let { request ->
        DialogBox(t(R.string.confirm_change), { prompt = null }) {
            val level = Friction.required(f.now, f.active, f.config.profiles)
            val wait = f.active.maxOfOrNull { it.rule.waitMinutes } ?: 0
            val left = (f.s.cooldown ?: f.now) + wait * MIN - time(f)
            var pin by remember { mutableStateOf("") }
            var typed by remember { mutableStateOf("") }
            val words = remember { List(50) { t(R.string.words).split(" ").random() }.joinToString(" ") }
            when (level) {
                Level.Locked -> Text(t(R.string.locked_note))
                Level.Cooldown -> Text(remaining(left))
                Level.Challenge -> {
                    Text(words)
                    Field(t(R.string.challenge), typed) { typed = it }
                }
                Level.Relaxed -> Text(t(R.string.relaxed_note))
            }
            if (f.options.friend.isNotEmpty()) Field(t(R.string.friend), pin, true) { pin = it }
            Action(
                t(R.string.confirm),
                level != Level.Locked && (level != Level.Challenge || typed == words) &&
                    (level != Level.Cooldown || left <= 0)
            ) { submit(request, level, pin) }
        }
    }
    pass?.let { pkg ->
        DialogBox(t(R.string.emergency), { pass = null }) {
            var target by remember { mutableStateOf(pkg) }
            var reason by remember { mutableStateOf("") }
            var friend by remember { mutableStateOf("") }
            val allowed = Friction.canPass(f.now, f.zone, f.s.passes, f.options.refill, f.options.weekly)
            if (!allowed) Text(t(R.string.no_pass))
            Text(t(R.string.pass_warning, f.options.passMinutes))
            if (pkg.isNotBlank()) {
                Toggle(t(R.string.all_apps), target.isBlank()) { target = if (it) "" else pkg }
            } else {
                Field(t(R.string.package_id), target) { target = it.trim() }
            }
            Field(t(R.string.reason), reason) { reason = it }
            if (f.options.friend.isNotEmpty()) Field(t(R.string.friend), friend, true) { friend = it }
            Action(t(R.string.use_pass), allowed && reason.isNotBlank()) {
                runTask {
                    if (f.options.friend.isNotBlank()) check(Pin.matches(friend, f.options.friend))
                    engine.pass(target.ifBlank { null }, reason)
                    pass = null
                }
            }
        }
    }
}

@AndroidEntryPoint
class BlockScreen : FragmentActivity() {
    @Inject lateinit var engine: EnforcementCoordinator
    private var pkg by mutableStateOf("")
    private var protected by mutableStateOf(false)
    private fun home() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishAndRemoveTask()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pkg = intent.getStringExtra("pkg").orEmpty()
        protected = intent.getBooleanExtra("protected", false)
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        pkg = intent.getStringExtra("pkg").orEmpty()
        protected = intent.getBooleanExtra("protected", false)
        val ui = Ui(this, engine)
        engine.sync()
        setContent {
            BackHandler { home() }
            ui.Theme {
                val frame by engine.frame.collectAsState()
                frame?.let { f ->
                    val d = f.decision(pkg)
                    LaunchedEffect(f, pkg) { if (!f.on || (!protected && !d.blocked)) home() }
                    with(ui) {
                        Scaffold { pad ->
                            Box(Modifier.padding(pad)) {
                                Page {
                                    Spacer(Modifier.height(32.dp))
                                    AppIcon(pkg, 76)
                                    Title(
                                        remember(pkg) {
                                            runCatching { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() }.getOrDefault(pkg)
                                        }
                                    )
                                    val end = d.until ?: f.until ?: f.now
                                    Text(t(R.string.blocked, end.hm(f.zone)))
                                    Title(remaining(end - time(f)))
                                    Text(f.active.joinToString { it.rule.name + " · " + it.rule.profile })
                                    Text(remember(pkg) { f.options.lines.random() })
                                    val sessions = remember(store) { store.dao.byKind("session") }
                                    val events by sessions.collectAsState(emptyList())
                                    Text(t(R.string.streak, remember(events) { streak(events).first }))
                                    Action(t(R.string.go_home)) { home() }
                                    var open by remember { mutableStateOf(false) }
                                    Action(t(R.string.allowed_app)) { open = !open }
                                    if (open) {
                                        val apps = installedApps()
                                        remember(apps, f) { apps.orEmpty().filter { !f.decision(it.pkg).blocked } }.forEach { app ->
                                            Action(app.label) {
                                                packageManager.getLaunchIntentForPackage(app.pkg)?.let { startActivity(it) }
                                                finish()
                                            }
                                        }
                                    }
                                    Action(t(R.string.emergency)) { pass = pkg }
                                }
                                Dialogs(f)
                            }
                        }
                    }
                }
            }
        }
    }
}

fun streak(events: List<Event>): Pair<Int, Int> {
    val days = events.filter { it.kind == "session" }.map { it.time.local(java.time.ZoneId.systemDefault()).toLocalDate() }.distinct().sorted()
    var run = 0
    var best = 0
    days.forEachIndexed { index, date ->
        run = if (days.getOrNull(index - 1) == date.minusDays(1)) run + 1 else 1
        best = maxOf(run, best)
    }
    return (if (days.lastOrNull()?.isBefore(java.time.LocalDate.now().minusDays(1)) == false) run else 0) to best
}
