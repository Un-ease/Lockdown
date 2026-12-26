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
import androidx.compose.ui.text.font.FontFamily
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
    val needsAttention by engine.needsAttention.collectAsState()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item { Title(t(R.string.settings)) }
            f.s.pending?.let { item { PendingChange(f, it) } }
            item {
                Group {
                    Item(t(R.string.health), t(if (needsAttention) R.string.missing else R.string.ready)) { go("Health") }
                    Item(t(R.string.owner), t(R.string.owner_detail)) { go("Owner") }
                }
            }
            item { Section(t(R.string.appearance_heading)) }
            item {
                val themes = t(R.string.themes).split("|")
                Segments(themes, listOf("System", "Light", "Dark").indexOf(appearance.first)) { i ->
                    runTask { store.appearance(listOf("System", "Light", "Dark")[i], appearance.second) }
                }
            }
            item { Group { Toggle(t(R.string.haptics), appearance.second) { runTask { store.appearance(appearance.first, it) } } } }
            item {
                Section(t(R.string.protection_heading))
                Note(t(R.string.delay_note), Modifier.padding(top = 4.dp))
            }
            item {
                Group {
                    Toggle(t(R.string.protect), o.protect, t(R.string.protect_hint)) { save(o.copy(protect = it)) }
                    Toggle(t(R.string.gate), o.appGate, t(R.string.gate_hint)) {
                        if (it && !host.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
                            message(t(R.string.secure))
                        } else {
                            save(o.copy(appGate = it))
                        }
                    }
                    Toggle(t(R.string.dnd_toggle), o.dnd, t(R.string.dnd_hint)) { save(o.copy(dnd = it)) }
                    Toggle(t(R.string.digest_toggle), o.digest, t(R.string.digest_hint)) { save(o.copy(digest = it)) }
                    Toggle(t(R.string.summary), o.summary, t(R.string.summary_hint)) { save(o.copy(summary = it)) }
                }
            }
            item { Section(t(R.string.limits_heading)) }
            item { Limits(o, ::save) }
            item { Section(t(R.string.friend_heading)) }
            item {
                Panel {
                    Note(t(R.string.friend_note))
                    Field(t(R.string.pin_label), pin, true) { pin = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action(t(R.string.set_pin), pin.matches(Regex("[0-9]{4,12}"))) {
                            val value = pin
                            pin = ""
                            runTask { save(o.copy(friend = Pin.hash(value))) }
                        }
                        if (o.friend.isNotEmpty()) TextButton({ save(o.copy(friend = "")) }) { Text(t(R.string.clear_pin)) }
                    }
                }
            }
            item { Section(t(R.string.backup_heading)) }
            item {
                Group {
                    Item(t(R.string.export), t(R.string.backup_note)) { export.launch("lockdown.json") }
                    Item(t(R.string.import_json)) { load.launch(arrayOf("application/json", "text/plain")) }
                }
            }
        }
    }
}

@Composable
private fun Ui.Limits(o: Options, save: (Options) -> Unit) = Panel {
    var delay by remember(o) { mutableStateOf(o.delay.toString()) }
    var passes by remember(o) { mutableStateOf(o.weekly.toString()) }
    var duration by remember(o) { mutableStateOf(o.passMinutes.toString()) }
    var quick by remember(o) { mutableStateOf(o.quick.toString()) }
    var saved by remember(o) { mutableStateOf(o.savedMinutes.toString()) }
    var lines by remember(o) { mutableStateOf(o.lines.joinToString("\n")) }
    var contact by remember(o) { mutableStateOf(o.contact) }
    var refill by remember(o) { mutableIntStateOf(o.refill) }
    var boundary by remember(o) { mutableIntStateOf(o.boundary) }
    val minutes = t(R.string.unit_min)
    NumberField(t(R.string.delay), delay, 1..168, t(R.string.unit_hours)) { delay = it }
    NumberField(t(R.string.weekly_limit), passes, 0..100, t(R.string.unit_week)) { passes = it }
    NumberField(t(R.string.pass_time), duration, 1..60, minutes) { duration = it }
    Text(t(R.string.refill))
    Choices(days(), days()[refill - 1]) { refill = days().indexOf(it) + 1 }
    NumberField(t(R.string.quick), quick, 1..1440, minutes) { quick = it }
    NumberField(t(R.string.estimate), saved, 1..120, minutes) { saved = it }
    ClockPick(t(R.string.boundary), boundary, Modifier.fillMaxWidth()) { boundary = it }
    Note(t(R.string.boundary_hint))
    Field(t(R.string.motivation), lines, hint = t(R.string.lines_hint), lines = 2) { lines = it }
    Field(t(R.string.contact), contact, hint = t(R.string.contact_hint)) { contact = it.trim() }
    val new = runCatching {
        o.copy(
            delay = delay.toInt(),
            weekly = passes.toInt(),
            passMinutes = duration.toInt(),
            quick = quick.toInt(),
            savedMinutes = saved.toInt(),
            lines = lines.lines().filter(String::isNotBlank),
            contact = contact,
            refill = refill,
            boundary = boundary
        )
    }.getOrNull()
    Primary(t(R.string.save), new != null && new != o) { new?.let(save) }
}

private val optionNames = mapOf(
    "delay" to R.string.delay, "weekly" to R.string.weekly_limit, "passMinutes" to R.string.pass_time,
    "refill" to R.string.refill, "boundary" to R.string.boundary, "budgets" to R.string.budget,
    "domains" to R.string.sites, "digest" to R.string.digest_toggle, "dnd" to R.string.dnd_toggle,
    "summary" to R.string.summary, "savedMinutes" to R.string.estimate, "lines" to R.string.motivation,
    "quick" to R.string.quick, "appGate" to R.string.gate, "friend" to R.string.friend,
    "contact" to R.string.contact, "protect" to R.string.protect,
    "restrictions" to R.string.change_restrictions, "hide" to R.string.hide
)

@Composable
private fun Ui.PendingChange(f: Frame, pending: Pending) = Panel {
    val changes = remember(pending, f.config) {
        val new = codec.encodeToJsonElement(pending.config.options).jsonObject
        val old = codec.encodeToJsonElement(f.options).jsonObject
        buildList {
            if (pending.config.rules != f.config.rules) add(R.string.change_rules)
            if (pending.config.profiles != f.config.profiles) add(R.string.change_profiles)
            new.keys.filter { new[it] != old[it] }.mapNotNullTo(this) { optionNames[it] }
        }
    }
    Text(t(R.string.pending), style = MaterialTheme.typography.titleMedium)
    Text(changes.joinToString { t(it) })
    Note(t(R.string.applies, host.moment(pending.requested + pending.hours * 60 * MIN, f.now, f.zone)))
    Action(t(R.string.cancel)) { runTask { engine.reconcile { it.s.copy(pending = null) } } }
}

@Composable
fun Ui.Owner(f: Frame) = Page {
    Title(t(R.string.owner))
    val owner = Packages.owner(host)
    Text(if (owner) t(R.string.owner_active) else t(R.string.owner_guide))
    if (!owner) {
        val command = "adb shell dpm set-device-owner org.lockdown/.admin.Admin"
        Panel {
            Text(command, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            Action(t(R.string.copy)) {
                host.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ADB", command))
            }
        }
        Note(t(R.string.trouble))
    }
    if (owner) OwnerControls(f)
    if (!f.s.onboard) TextButton({ go("Home") }) { Text(t(R.string.previous)) }
}

@Composable
private fun Ui.OwnerControls(f: Frame) {
    val o = f.options
    val descriptions = t(R.string.restrictions).split("|")
    Section(t(R.string.change_restrictions))
    Note(t(R.string.danger))
    Group {
        DeviceOwnerEnforcer.keys.forEachIndexed { index, key ->
            Toggle(descriptions[index], key in o.restrictions) {
                edit(f, f.config.copy(options = o.copy(restrictions = if (it) o.restrictions + key else o.restrictions - key)))
            }
        }
        Toggle(t(R.string.hide), o.hide, t(R.string.hide_hint)) { edit(f, f.config.copy(options = o.copy(hide = it))) }
    }
    Note(t(R.string.remove_note))
    val requested = f.s.removal
    if (requested == null) {
        Action(t(R.string.remove)) { runTask { engine.requestRemoval() } }
        return
    }
    val left = requested + DAY - time(f)
    val continuous = f.on && f.until!! >= f.now + 7 * DAY && f.s.sessions.isEmpty()
    if (left > 0) Text(remaining(left), style = MaterialTheme.typography.displaySmall)
    Primary(if (continuous) t(R.string.end_continuous) else t(R.string.finish_remove), left <= 0 && (!f.on || continuous)) {
        runTask {
            engine.remove(continuous)
            go("Home")
        }
    }
    TextButton({ runTask { engine.reconcile { it.s.copy(removal = null) } } }) { Text(t(R.string.cancel)) }
}
