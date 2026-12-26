@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.widget.Toast
import androidx.biometric.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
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
        val result = engine.reconcile { f ->
            check(f.config == request.before)
            val new = request.config
            val weakening = request.stop || (new != null && !new.tighter(f.config, f.defaultBlocks))
            if (new != null && new.delayed(f.config) && f.on) error("Delayed settings require free time")
            val level = Friction.required(f.now, f.active, f.config.profiles)
            val wait = f.active.maxOfOrNull { it.rule.waitMinutes } ?: 0
            val friend = f.options.friend
            if (request.stop && f.s.sessions.any { it.locked }) error("Committed session")
            if (f.on && weakening) {
                val blocked = level == Level.Locked || (
                    level == Level.Cooldown &&
                        (f.s.cooldown == null || f.now < f.s.cooldown + wait * MIN)
                    ) ||
                    (level == Level.Challenge && approved != level) ||
                    (friend.isNotBlank() && !Pin.matches(pin, friend))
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
            if (!needs && result.s.pending != null) message(t(R.string.pending_note))
            if (request.onboarding && !needs) host.startForegroundService(android.content.Intent(host, Watch::class.java))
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
            Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}

@Composable
fun Title(label: String) = Text(label, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick, enabled = enabled) { Text(label) }
}

@Composable
fun Toggle(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, onValueChange = change).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
fun Field(label: String, value: String, secret: Boolean = false, set: (String) -> Unit) {
    OutlinedTextField(
        value,
        set,
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable
fun Choices(items: List<String>, selected: String, choose: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { FilterChip(it == selected, { choose(it) }, { Text(it) }) }
    }
}

@Composable
fun Ui.DialogBox(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(close) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Title(title)
                content()
                TextButton(close) { Text(t(R.string.cancel)) }
            }
        }
    }
}

fun remaining(delta: Long): String {
    val seconds = (delta / 1000).coerceAtLeast(0)
    return "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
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
