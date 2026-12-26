@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.*
import kotlinx.serialization.json.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

@Serializable
data class Backup(val config: Config, val theme: String, val haptics: Boolean)

@Composable
fun Ui.SettingsPage(f: Frame) {
    val appearance by store.appearance.collectAsState("System" to true)
    val o = f.options
    fun save(new: Options) = edit(f, f.config.copy(options = new))
    var pin by remember { mutableStateOf("") }
    var delay by remember(o) { mutableStateOf(o.delay.toString()) }
    var passes by remember(o) { mutableStateOf(o.weekly.toString()) }
    var duration by remember(o) { mutableStateOf(o.passMinutes.toString()) }
    var quick by remember(o) { mutableStateOf(o.quick.toString()) }
    var saved by remember(o) { mutableStateOf(o.savedMinutes.toString()) }
    var lines by remember(o) { mutableStateOf(o.lines.joinToString("\n")) }
    var contact by remember(o) { mutableStateOf(o.contact) }
    var refill by remember(o) { mutableIntStateOf(o.refill) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runTask {
                val backup = Backup(f.config.copy(options = o.copy(contact = "", friend = "")), appearance.first, appearance.second)
                checkNotNull(host.contentResolver.openOutputStream(uri, "wt")).use { it.write(codec.encodeToString(backup).toByteArray()) }
                message(t(R.string.saved))
            }
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runTask {
                val data = checkNotNull(host.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val buffer = CharArray(1024 * 1024)
                    var size = 0
                    while (size < buffer.size) {
                        val count = reader.read(buffer, size, buffer.size - size)
                        if (count < 0) break
                        size += count
                    }
                    require(size > 0 && reader.read() == -1)
                    codec.decodeFromString<Backup>(String(buffer, 0, size))
                }
                require(data.theme in listOf("System", "Light", "Dark"))
                val config = data.config.copy(options = data.config.options.copy(contact = o.contact, friend = o.friend))
                require(DeviceOwnerEnforcer.keys.containsAll(config.options.restrictions))
                edit(f, config)
                store.appearance(data.theme, data.haptics)
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Title(t(R.string.settings))
                    Action(t(R.string.health)) { go("Health") }
                    Action(t(R.string.owner)) { go("Owner") }
                    Text(t(R.string.appearance_heading), style = MaterialTheme.typography.titleMedium)
                    val themes = t(R.string.themes).split("|")
                    Choices(themes, appearance.first) { runTask { store.appearance(it, appearance.second) } }
                    Toggle(t(R.string.haptics), appearance.second) { runTask { store.appearance(appearance.first, it) } }
                    val pending = f.s.pending
                    if (pending != null) {
                        Panel {
                            Title(t(R.string.pending))
                            Text((pending.requested + pending.hours * 60 * MIN).local(f.zone).toString())
                            val json = codec.encodeToJsonElement(pending.config).jsonObject
                            val old = codec.encodeToJsonElement(f.config).jsonObject
                            json.forEach { (key, value) ->
                                if (old[key] != value) {
                                    if (key == "options") {
                                        Text(value.jsonObject.keys.filter { old[key]?.jsonObject?.get(it) != value.jsonObject[it] }.joinToString())
                                    } else {
                                        Text(key)
                                    }
                                }
                            }
                            Action(t(R.string.cancel)) { runTask { engine.reconcile { it.s.copy(pending = null) } } }
                        }
                    }
                    Text(t(R.string.protection_heading), style = MaterialTheme.typography.titleMedium)
                    Text(t(R.string.delay_note), style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                Panel {
                    Toggle(t(R.string.protect), o.protect) { save(o.copy(protect = it)) }
                    Toggle(t(R.string.digest), o.digest) { save(o.copy(digest = it)) }
                    Toggle(t(R.string.dnd), o.dnd) { save(o.copy(dnd = it)) }
                    Toggle(t(R.string.summary), o.summary) { save(o.copy(summary = it)) }
                    ClockPick(t(R.string.boundary), o.boundary) { save(o.copy(boundary = it)) }
                    Toggle(t(R.string.gate), o.appGate) {
                        if (it && !host.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
                            message(t(R.string.secure))
                        } else {
                            save(o.copy(appGate = it))
                        }
                    }
                }
            }
            item {
                Panel {
                    Text(t(R.string.limits_heading), style = MaterialTheme.typography.titleMedium)
                    Field(t(R.string.delay), delay) { delay = it }
                    Field(t(R.string.weekly_limit), passes) { passes = it }
                    Field(t(R.string.pass_time), duration) { duration = it }
                    Text(t(R.string.refill))
                    Choices(days(), days()[refill - 1]) { refill = days().indexOf(it) + 1 }
                    Field(t(R.string.quick), quick) { quick = it }
                    Field(t(R.string.estimate), saved) { saved = it }
                    Field(t(R.string.motivation), lines) { lines = it }
                    Text(t(R.string.sms))
                    Field(t(R.string.contact), contact) { contact = it.trim() }
                    val settings = runCatching {
                        o.copy(
                            delay = delay.toInt(),
                            weekly = passes.toInt(),
                            passMinutes = duration.toInt(),
                            quick = quick.toInt(),
                            savedMinutes = saved.toInt(),
                            lines = lines.lines().filter(String::isNotBlank),
                            contact = contact,
                            refill = refill
                        )
                    }.getOrNull()
                    if (settings == null) Text(t(R.string.action_error))
                    Action(t(R.string.save), settings != null) { save(settings!!) }
                }
            }
            item {
                Panel {
                    Text(t(R.string.friend_heading), style = MaterialTheme.typography.titleMedium)
                    Field(t(R.string.friend), pin, true) { pin = it }
                    Action(t(R.string.set_pin), pin.matches(Regex("[0-9]{4,12}"))) {
                        val value = pin
                        pin = ""
                        runTask { save(o.copy(friend = Pin.hash(value))) }
                    }
                    if (o.friend.isNotEmpty()) Action(t(R.string.clear_pin)) { save(o.copy(friend = "")) }
                }
            }
            item { Text(t(R.string.backup_heading), style = MaterialTheme.typography.titleMedium) }
            item { Text(t(R.string.backup_note)) }
            item { Action(t(R.string.export)) { export.launch("lockdown.json") } }
            item { Action(t(R.string.import_json)) { load.launch(arrayOf("application/json", "text/plain")) } }
        }
    }
}

@Composable
fun Ui.Owner(f: Frame) = Page {
    Title(t(R.string.owner))
    val owner = Packages.owner(host)
    Text(if (owner) t(R.string.owner_active) else t(R.string.owner_guide))
    val command = "adb shell dpm set-device-owner org.lockdown/.admin.Admin"
    Text(command)
    Action(t(R.string.copy)) {
        host.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ADB", command))
    }
    Text(t(R.string.trouble))
    if (owner) {
        val o = f.options
        Text(t(R.string.danger))
        val descriptions = t(R.string.restrictions).split("|")
        DeviceOwnerEnforcer.keys.forEachIndexed { index, key ->
            Toggle(descriptions[index], key in o.restrictions) {
                edit(f, f.config.copy(options = o.copy(restrictions = if (it) o.restrictions + key else o.restrictions - key)))
            }
        }
        Toggle(t(R.string.hide), o.hide) {
            edit(f, f.config.copy(options = o.copy(hide = it)))
        }
        val requested = f.s.removal
        if (requested == null) {
            Action(t(R.string.remove)) { runTask { engine.requestRemoval() } }
        } else {
            val left = requested + DAY - time(f)
            Text(remaining(left))
            val continuous = f.on && f.until!! >= f.now + 7 * DAY && f.s.sessions.isEmpty()
            Text(t(R.string.remove_note))
            Action(if (continuous) t(R.string.end_continuous) else t(R.string.finish_remove), left <= 0 && (!f.on || continuous)) {
                runTask {
                    engine.remove(continuous)
                    go("Home")
                }
            }
            Action(t(R.string.cancel)) { runTask { engine.reconcile { it.s.copy(removal = null) } } }
        }
    }
    if (!f.s.onboard) Action(t(R.string.previous)) { go("Home") }
}
