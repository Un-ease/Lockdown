@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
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
    Title(t(R.string.app_name))
    StatusRing(f)
    val needsAttention by engine.needsAttention.collectAsState()
    if (needsAttention) Action(t(R.string.missing)) { go("Health") }
    SessionActions(f)
    Action(t(R.string.digest)) { go("Digest") }
}

@Composable
private fun Ui.StatusRing(f: Frame) {
    val now = if (f.until == null) f.now else time(f)
    val since = remember(f.until, f.on) { f.s.activeSince ?: f.now }
    val progress by animateFloatAsState(
        ((f.until ?: now) - now).coerceAtLeast(0).toFloat() /
            ((f.until ?: now) - since).coerceAtLeast(1),
        label = "remaining"
    )
    Panel {
        Box(Modifier.align(Alignment.CenterHorizontally).size(188.dp), Alignment.Center) {
            CircularProgressIndicator({ progress.coerceIn(0f, 1f) }, Modifier.fillMaxSize(), strokeWidth = 10.dp)
            Text(f.until?.let { remaining(it - now) } ?: "∞", style = MaterialTheme.typography.titleLarge)
        }
        Title(host.status(f))
        Text(f.active.joinToString { it.rule.name }.ifEmpty { f.windows.firstOrNull()?.rule?.name.orEmpty() })
        f.windows.firstOrNull { it.start > (if (f.on) f.until!! else f.now) }?.let {
            Text(t(R.string.tile_next, it.start.local(f.zone).toLocalDate().toString() + " " + it.start.hm(f.zone)))
        }
        if (f.on) Action(t(R.string.emergency)) { pass = "" }
    }
}

@Composable
private fun Ui.SessionActions(f: Frame) {
    Panel {
        Title(t(R.string.focus_now))
        var locked by remember { mutableStateOf(false) }
        Toggle(t(R.string.commit), locked) { locked = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in listOf(25, 60, 120)) Action(t(R.string.minutes, m)) { runTask { engine.focus(m, locked = locked) } }
        }
        var custom by remember { mutableStateOf(false) }
        Action(t(R.string.custom)) { custom = !custom }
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
        if (f.s.sessions.isNotEmpty()) Action(t(R.string.stop), f.s.sessions.none { it.locked }) { stop(f) }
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
