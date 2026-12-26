@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.widget.Toast
import androidx.biometric.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import java.security.*
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

class Ui(val host: FragmentActivity, val engine: EnforcementCoordinator) {
    val scope get() = engine.scope
    val store get() = engine.store
    var route by mutableStateOf("Home")
        private set
    var navigator: NavHostController? = null
    var prompt by mutableStateOf<Request?>(null)
    var unlock by mutableStateOf(false)
    var pass by mutableStateOf<String?>(null)
    var editing by mutableStateOf<Rule?>(null)
    var revision by mutableIntStateOf(0)
    var buzz = true
    fun t(id: Int, vararg args: Any) = host.getString(id, *args)
    fun message(text: String) = host.runOnUiThread { Toast.makeText(host, text, Toast.LENGTH_LONG).show() }

    fun runTask(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                android.util.Log.e("Lockdown", "Action failed", e)
                message(t(R.string.action_error))
            }
        }
    }
    fun go(page: String, feedback: Boolean = true) {
        host.runOnUiThread {
            val nav = navigator
            if (nav == null) {
                route = page
            } else if (nav.currentDestination?.route != page) {
                if (page in tabs) {
                    // Never restore a detail screen when the user chooses its parent tab.
                    while (nav.currentDestination?.route !in tabs && nav.previousBackStackEntry != null) {
                        if (!nav.popBackStack()) break
                    }
                    nav.popBackStack("Home", inclusive = false, saveState = true)
                }
                if (page != "Home") {
                    nav.navigate(page) {
                        launchSingleTop = true
                        restoreState = page in tabs
                    }
                }
            } else {
                return@runOnUiThread
            }
            if (feedback && buzz) host.window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    fun attach(nav: NavHostController) {
        navigator = nav
        if (route != "Home") go(route, feedback = false)
        route = "Home"
    }

    data class Request(val before: Config, val config: Config?, val stop: Boolean, val onboarding: Boolean)
    fun edit(f: Frame, config: Config, onboarding: Boolean = false) = submit(Request(f.config, config, false, onboarding))
    fun stop(f: Frame) = submit(Request(f.config, null, true, false))

    fun submit(request: Request, approved: Level? = null, pin: String = "") = runTask {
        var needs = false
        var refused = false
        var wrongPin = false
        val result = engine.reconcile { f ->
            check(f.config == request.before)
            val new = request.config
            val weakening = request.stop || (new != null && !new.tighter(f.config, f.defaultBlocks))
            if (new != null && new.delayed(f.config) && f.on) {
                refused = true
                return@reconcile f.s
            }
            val level = Friction.required(f.now, f.active, f.config.profiles)
            val wait = f.active.maxOfOrNull { it.rule.waitMinutes } ?: 0
            val friend = f.options.friend
            if (request.stop && f.s.sessions.any { it.locked }) error("Committed session")
            if (f.on && weakening) {
                wrongPin = friend.isNotBlank() && !Pin.matches(pin, friend)
                val blocked = level == Level.Locked || (
                    level == Level.Cooldown &&
                        (f.s.cooldown == null || f.now < f.s.cooldown + wait * MIN)
                    ) ||
                    (level == Level.Challenge && approved != level) ||
                    wrongPin
                if (blocked) {
                    needs = true
                    return@reconcile if (level == Level.Cooldown) f.s.copy(cooldown = f.s.cooldown ?: f.now) else f.s
                }
            }
            if (request.stop) {
                f.s.copy(sessions = emptyList(), cooldown = null)
            } else {
                f.s.request(checkNotNull(new), f.now, f.on).copy(onboard = request.onboarding || f.s.onboard)
            }
        }
        withContext(Dispatchers.Main) {
            prompt = if (needs) request else null
            if (refused) message(t(R.string.refused))
            if (needs && approved != null && wrongPin) message(t(R.string.wrong_pin))
            if (!needs && !refused && result.s.pending != null) message(t(R.string.pending_note))
            if (request.onboarding && !needs && !refused) host.startForegroundService(android.content.Intent(host, Watch::class.java))
        }
    }

    fun authenticate() {
        val prompt = BiometricPrompt(
            host,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlock = true
                }
                override fun onAuthenticationError(code: Int, error: CharSequence) {
                    message(error.toString())
                }
            }
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(t(R.string.unlock))
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                ).build()
        )
    }
}

object Pin {
    private fun derive(pin: String, salt: ByteArray) = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 120000, 256)).encoded
    fun hash(pin: String): String {
        require(pin.matches(Regex("[0-9]{4,12}")))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return Base64.getEncoder().encodeToString(salt + derive(pin, salt))
    }
    fun matches(pin: String, stored: String): Boolean {
        if (pin.isBlank()) return false
        val bytes = Base64.getDecoder().decode(stored)
        return MessageDigest.isEqual(bytes.copyOfRange(16, bytes.size), derive(pin, bytes.copyOf(16)))
    }
}

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content
        )
    }
}

@Composable
fun Title(label: String, modifier: Modifier = Modifier) =
    Text(label, modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)

@Composable
fun Section(label: String) = Text(
    label,
    Modifier.padding(top = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
    fontWeight = FontWeight.SemiBold
)

@Composable
fun Note(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** A card for free-form content. Use [Group] when the content is a list of [Item] or [Toggle] rows. */
@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) = Group {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(vertical = 4.dp), content = content)
    }
}

@Composable
private fun Labels(label: String, detail: String?, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        if (!detail.isNullOrBlank()) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Item(label: String, detail: String? = null, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        leading?.invoke()
        Labels(label, detail, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The main action of a screen or dialog. Everything else is an [Action] or a text button. */
@Composable
fun Primary(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled, shape = MaterialTheme.shapes.large) { Text(label) }
}

@Composable
fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick, enabled = enabled) { Text(label) }
}

@Composable
fun Toggle(label: String, checked: Boolean, hint: String? = null, enabled: Boolean = true, inset: Dp = 16.dp, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change)
            .heightIn(min = 56.dp).padding(horizontal = inset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Labels(label, hint, Modifier.weight(1f).padding(end = 16.dp))
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
fun Option(label: String, detail: String? = null, selected: Boolean, choose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose)
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        RadioButton(selected, null)
        Labels(label, detail, Modifier.weight(1f))
    }
}

@Composable
fun Field(label: String, value: String, secret: Boolean = false, hint: String? = null, lines: Int = 1, set: (String) -> Unit) {
    OutlinedTextField(
        value,
        set,
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = lines == 1,
        minLines = lines,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.NumberPassword) else KeyboardOptions.Default,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable
fun NumberField(label: String, value: String, range: IntRange, unit: String, modifier: Modifier = Modifier, hint: String? = null, set: (String) -> Unit) {
    val wrong = value.toIntOrNull() !in range
    OutlinedTextField(
        value,
        { text -> set(text.filter(Char::isDigit).take(4)) },
        modifier.fillMaxWidth(),
        label = { Text(label, maxLines = 1) },
        suffix = { Text(unit, maxLines = 1) },
        isError = wrong,
        supportingText = if (wrong) {
            { Text("${range.first} – ${range.last}") }
        } else {
            hint?.let { { Text(it) } }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

@Composable
fun Choices(items: List<String>, selected: String, choose: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { FilterChip(it == selected, { choose(it) }, { Text(it) }) }
    }
}

/** Two to four short, mutually exclusive options. */
@Composable
fun Segments(items: List<String>, selected: Int, choose: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        items.forEachIndexed { i, label ->
            SegmentedButton(i == selected, { choose(i) }, SegmentedButtonDefaults.itemShape(i, items.size), icon = {}) { Text(label, maxLines = 1) }
        }
    }
}

@Composable
fun Ui.DialogBox(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(close) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                content()
                TextButton(close, Modifier.align(Alignment.End)) { Text(t(R.string.cancel)) }
            }
        }
    }
}

@Composable
fun Ui.appName(pkg: String): String = remember(pkg) { Packages.label(host, pkg) }

fun remaining(delta: Long): String {
    val seconds = (delta / 1000).coerceAtLeast(0)
    return if (seconds >= 3600) {
        "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        "%02d:%02d".format(seconds / 60, seconds % 60)
    }
}

fun Ui.span(ms: Long): String {
    val minutes = (ms / MIN).toInt()
    return if (minutes >= 60) t(R.string.span_hours, minutes / 60, minutes % 60) else t(R.string.minutes, minutes)
}

@Composable
fun Ui.time(f: Frame): Long {
    var now by remember(f.now) { mutableLongStateOf(f.liveNow()) }
    LaunchedEffect(f.now) {
        host.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                now = f.liveNow()
                delay(1000)
            }
        }
    }
    return now
}
