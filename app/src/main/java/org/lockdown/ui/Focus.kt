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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontStyle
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
        Text(t(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        IconButton({ go("Digest") }) { Icon(Icons.Default.Notifications, t(R.string.digest)) }
    }
    val needsAttention by engine.needsAttention.collectAsState()
    val connected by Guard.connectionState.collectAsState()
    if (!connected || needsAttention) {
        Surface(onClick = { go("Health") }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, null, Modifier.size(20.dp))
                Text(
                    t(if (connected) R.string.missing else R.string.disconnected),
                    Modifier.padding(horizontal = 12.dp).weight(1f),
                    style = MaterialTheme.typography.labelLarge
                )
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
            }
        }
    }
    StatusCard(f)
    if (f.on || f.s.sessions.isNotEmpty()) ActiveActions(f)
    if (f.s.sessions.isEmpty()) SessionActions(f)
}

internal fun nightSky() = Brush.verticalGradient(listOf(Color(0xFF112A42), Color(0xFF485982)))

@Composable
private fun Ui.StatusCard(f: Frame) {
    val night = f.on || MaterialTheme.colorScheme.surface.luminance() < .4f
    val sky = remember(night, f.on) {
        when {
            f.on -> nightSky()
            night -> Brush.verticalGradient(listOf(Color(0xFF173C40), Color(0xFF3E716D)))
            else -> Brush.verticalGradient(listOf(Color(0xFFFFF3D9), Color(0xFFFFD6A6)))
        }
    }
    val ink = if (night) Color(0xFFF6FAFF) else Color(0xFF193F3A)
    val now = if (f.until == null) f.now else time(f)
    val since = remember(f.until, f.on) { f.s.activeSince ?: f.now }
    val progress = f.until?.let { (it - now).toFloat() / (it - since).coerceAtLeast(1) }
    Surface(shape = MaterialTheme.shapes.extraLarge, contentColor = ink) {
        Column(Modifier.fillMaxWidth().background(sky)) {
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 22.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(host.status(f), style = MaterialTheme.typography.titleMedium)
                Text(
                    f.until?.let { remaining(it - now) } ?: t(R.string.free_now),
                    style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                val names = (if (f.on) f.active else f.windows.take(1)).map {
                    if (it.rule.id.startsWith("focus:")) t(R.string.focus_session) else it.rule.name
                }.distinct().joinToString()
                if (names.isNotBlank()) {
                    Text(if (f.on) names else t(R.string.up_next, names), style = MaterialTheme.typography.bodyLarge)
                }
                f.s.passes.filter { f.now in it.start until it.end }.maxByOrNull { it.end }?.let { pass ->
                    val scope = pass.pkg?.let { " · " + Packages.label(host, it) }.orEmpty()
                    Text(t(R.string.pass_active, host.clock(pass.end, f.zone)) + scope, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Horizon(night, progress)
        }
    }
}

@Composable
private fun Ui.ActiveActions(f: Frame) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val size = Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp)
        if (f.s.sessions.isNotEmpty()) {
            FilledTonalButton({ stop(f) }, size, enabled = f.s.sessions.none { it.locked }, shape = MaterialTheme.shapes.large) {
                Text(t(R.string.stop), textAlign = TextAlign.Center)
            }
        }
        if (f.on) {
            OutlinedButton({ pass = "" }, size, shape = MaterialTheme.shapes.large) {
                Text(t(R.string.emergency), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Ui.SessionActions(f: Frame) {
    var locked by rememberSaveable { mutableStateOf(false) }
    var custom by rememberSaveable { mutableStateOf(false) }
    Section(t(R.string.focus_now))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (m in listOf(25, 60, 120)) {
            Button(
                { runTask { engine.focus(m, locked = locked) } },
                Modifier.weight(1f).heightIn(min = 56.dp),
                shape = MaterialTheme.shapes.large,
                colors = if (m == 25) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                contentPadding = PaddingValues(8.dp)
            ) { Text(t(R.string.minutes, m), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
        }
    }
    Group {
        Toggle(t(R.string.commit), locked, t(R.string.commit_hint)) { locked = it }
        Row(
            Modifier.fillMaxWidth().clickable { custom = !custom }.heightIn(min = 56.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(t(R.string.custom), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Icon(if (custom) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
        if (custom) CustomSession(f, locked)
    }
}

@Composable
private fun Ui.CustomSession(f: Frame, locked: Boolean) {
    var work by rememberSaveable { mutableStateOf("25") }
    var rest by rememberSaveable { mutableStateOf("5") }
    var cycles by rememberSaveable { mutableStateOf("4") }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(t(R.string.work), work, 1..1440, t(R.string.unit_min), Modifier.weight(1f)) { work = it }
            NumberField(t(R.string.rest), rest, 0..120, t(R.string.unit_min), Modifier.weight(1f)) { rest = it }
            NumberField(t(R.string.cycles), cycles, 1..24, "×", Modifier.weight(1f)) { cycles = it }
        }
        val now = time(f)
        val session = runCatching { Session(now, work.toInt(), rest.toInt(), cycles.toInt(), locked) }.getOrNull()
        if (session != null) Note(t(R.string.rounds_summary, session.cycles, session.work, host.moment(session.end, now, f.zone)))
        Primary(t(R.string.start), session != null) {
            session?.let { runTask { engine.focus(it.work, it.rest, it.cycles, it.locked) } }
        }
    }
}

@Composable
fun Ui.Dialogs(f: Frame) {
    prompt?.let { ConfirmChange(f, it) }
    pass?.let { EmergencyPass(f, it) }
}

@Composable
private fun Ui.ConfirmChange(f: Frame, request: Ui.Request) = DialogBox(t(R.string.confirm_change), { prompt = null }) {
    val level = Friction.required(f.now, f.active, f.config.profiles)
    val wait = f.active.maxOfOrNull { it.rule.waitMinutes } ?: 0
    val left = (f.s.cooldown ?: f.now) + wait * MIN - time(f)
    var pin by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    val words = remember { List(50) { t(R.string.words).split(" ").random() } }
    when (level) {
        Level.Locked -> Text(t(R.string.locked_note))
        Level.Cooldown -> {
            Text(remaining(left), style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"))
            Note(t(R.string.cooldown_note))
        }
        Level.Challenge -> {
            Text(words.joinToString(" "), style = MaterialTheme.typography.bodyMedium)
            Field(t(R.string.challenge), typed, lines = 3) { typed = it }
        }
        Level.Relaxed -> Unit
    }
    if (level != Level.Locked) {
        if (f.options.friend.isNotEmpty()) Field(t(R.string.friend), pin, true) { pin = it }
        val done = when (level) {
            Level.Challenge -> typed.lowercase().split(Regex("\\s+")).filter(String::isNotBlank) == words
            Level.Cooldown -> left <= 0
            else -> true
        }
        Primary(t(R.string.confirm), done && (f.options.friend.isEmpty() || pin.isNotBlank())) { submit(request, level, pin) }
    }
}

@Composable
private fun Ui.EmergencyPass(f: Frame, pkg: String) = DialogBox(t(R.string.emergency), { pass = null }) {
    var target by remember { mutableStateOf(pkg) }
    var single by remember { mutableStateOf(pkg.isNotBlank()) }
    var reason by remember { mutableStateOf("") }
    var friend by remember { mutableStateOf("") }
    val o = f.options
    val used = f.s.passes.count { it.start >= BlockPolicy.weekStart(f.now, f.zone, o.refill) }
    val left = (o.weekly - used).coerceAtLeast(0)
    if (!Friction.canPass(f.now, f.zone, f.s.passes, o.refill, o.weekly)) {
        Text(t(if (left == 0) R.string.no_pass else R.string.pass_running))
        return@DialogBox
    }
    Text(t(R.string.pass_warning, o.passMinutes))
    Note(t(R.string.passes_left, left, o.weekly))
    if (pkg.isNotBlank()) {
        Toggle(t(R.string.all_apps), !single, inset = 0.dp) { single = !it }
    } else {
        Toggle(t(R.string.one_app), single, inset = 0.dp) { single = it }
        if (single) {
            val apps = installedApps()
            val blocked = remember(apps, f) { apps.orEmpty().filter { f.decision(it.pkg).blocked } }
            LazyColumn(Modifier.heightIn(max = 220.dp)) {
                items(blocked, key = { it.pkg }) { app ->
                    Option(app.label, selected = target == app.pkg) { target = app.pkg }
                }
            }
        }
    }
    Field(t(R.string.reason), reason) { reason = it }
    if (o.friend.isNotEmpty()) Field(t(R.string.friend), friend, true) { friend = it }
    Primary(t(R.string.use_pass), reason.isNotBlank() && (!single || target.isNotBlank()) && (o.friend.isEmpty() || friend.isNotBlank())) {
        runTask {
            if (o.friend.isNotBlank() && !Pin.matches(friend, o.friend)) {
                message(t(R.string.wrong_pin))
            } else {
                engine.pass(target.takeIf { single }, reason)
                pass = null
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
            ui.Theme(alwaysNight = true) {
                val frame by engine.frame.collectAsState()
                frame?.let { f ->
                    val d = f.decision(pkg)
                    LaunchedEffect(f, pkg) { if (!f.on || (!protected && !d.blocked)) home() }
                    ui.Blocked(f, pkg, protected, d.until ?: f.until ?: f.now, { home() }) { app ->
                        packageManager.getLaunchIntentForPackage(app)?.let { startActivity(it) }
                        finish()
                    }
                    ui.Dialogs(f)
                }
            }
        }
    }
}

@Composable
private fun Ui.Blocked(f: Frame, pkg: String, protected: Boolean, end: Long, home: () -> Unit, open: (String) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(remember { nightSky() })) {
        Column(
            Modifier.weight(1f).widthIn(max = 480.dp).align(Alignment.CenterHorizontally).statusBarsPadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AppIcon(pkg, 64)
            Text(
                if (protected) t(R.string.blocked_settings) else t(R.string.blocked_app, appName(pkg)),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Text(
                remaining(end - time(f)),
                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold
            )
            Text(host.status(f))
            Text(
                remember(pkg) { f.options.lines.random() },
                Modifier.padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = FontStyle.Italic,
                textAlign = TextAlign.Center
            )
            Primary(t(R.string.go_home), onClick = home)
            TextButton({ choosing = true }) { Text(t(R.string.allowed_app)) }
            TextButton({ pass = pkg }) { Text(t(R.string.emergency)) }
        }
        Horizon(true, null)
        Box(Modifier.fillMaxWidth().background(FrontRidge).navigationBarsPadding())
    }
    if (choosing) {
        DialogBox(t(R.string.allowed_app), { choosing = false }) {
            val apps = installedApps()
            val allowed = remember(apps, f) { apps.orEmpty().filter { it.pkg != host.packageName && !f.decision(it.pkg).blocked } }
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(allowed, key = { it.pkg }) { app -> Item(app.label, leading = { AppIcon(app.pkg, 32) }) { open(app.pkg) } }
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
