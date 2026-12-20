@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

fun minute(m: Int) = "%02d:%02d".format(m / 60, m % 60)

@Composable
fun Ui.ClockPick(label: String, value: Int, change: (Int) -> Unit) {
    Action(label + "  " + minute(value)) {
        android.app.TimePickerDialog(host, { _, h, m -> change(h * 60 + m) }, value / 60, value % 60, true).show()
    }
}

@Composable
fun Ui.Strictness(level: Level, change: (Level) -> Unit) {
    val labels = t(R.string.levels).split("|")
    Choices(labels, labels[level.ordinal]) { change(Level.entries[labels.indexOf(it)]) }
    Text(
        when (level) {
            Level.Relaxed -> t(R.string.relaxed_note)
            Level.Cooldown -> t(R.string.wait_note)
            Level.Challenge -> t(R.string.type_note)
            Level.Locked -> t(R.string.locked_note)
        }
    )
}

@Composable
fun Ui.Schedules(f: Frame) = Page {
    Title(t(R.string.schedules))
    var editing by remember { mutableStateOf<Rule?>(null) }
    val rules = f.config.rules
    Action(t(R.string.add_schedule)) { editing = Rule(java.util.UUID.randomUUID().toString(), t(R.string.focus), start = 660, end = 1020, days = 31) }
    Action(t(R.string.morning)) { editing = Rule(java.util.UUID.randomUUID().toString(), t(R.string.morning)) }
    if (rules.isEmpty()) Text(t(R.string.empty))
    rules.forEach { rule ->
        Panel {
            Toggle(rule.name, rule.enabled) { enabled ->
                edit(f, f.config.copy(rules = rules.map { if (it.id == rule.id) rule.copy(enabled = enabled) else it }))
            }
            Text(minute(rule.start) + " → " + minute(rule.end) + " · " + rule.profile + " · " + t(R.string.levels).split("|")[rule.level.ordinal])
            Text(days().filterIndexed { i, _ -> rule.days and (1 shl i) != 0 }.joinToString())
            Action(t(R.string.edit)) { editing = rule }
        }
    }
    Title(t(R.string.timeline))
    val ranges = ScheduleEngine.merge(f.windows)
    repeat(7) { i ->
        val date = f.now.local(f.zone).toLocalDate().plusDays(i.toLong())
        val start = date.atMinute(0, f.zone)
        val end = date.plusDays(1).atMinute(0, f.zone)
        val parts = ranges.filter { it.first < end && it.last >= start }.map {
            maxOf(it.first, start).hm(f.zone) + " → " + if (it.last + 1 >= end) "24:00" else (it.last + 1).hm(f.zone)
        }
        Text("$date   " + parts.joinToString().ifBlank { "·" })
    }
    editing?.let { rule ->
        DialogBox(t(R.string.edit), { editing = null }) {
            var name by remember { mutableStateOf(rule.name) }
            var mask by remember { mutableIntStateOf(rule.days) }
            var start by remember { mutableIntStateOf(rule.start) }
            var end by remember { mutableIntStateOf(rule.end) }
            var profile by remember { mutableStateOf(rule.profile) }
            var smart by remember { mutableStateOf(rule.smart.toString()) }
            var wait by remember { mutableStateOf(rule.waitMinutes.toString()) }
            var level by remember { mutableStateOf(rule.level) }
            var peek by remember { mutableStateOf(rule.peekable) }
            var commit by remember { mutableStateOf(rule.commitAt) }
            Field(t(R.string.name), name) { name = it }
            FlowRow {
                days().forEachIndexed { i, day ->
                    val bit = 1 shl i
                    FilterChip(mask and bit != 0, { mask = mask xor bit }, { Text(day) })
                }
            }
            ClockPick(t(R.string.start), start) { start = it }
            ClockPick(t(R.string.end), end) { end = it }
            if (start > end) Text(t(R.string.overnight))
            Choices(f.config.profiles.keys.toList(), profile) { profile = it }
            Field(t(R.string.smart), smart) { smart = it }
            Strictness(level) { level = it }
            if (level == Level.Cooldown) Field(t(R.string.cooldown), wait) { wait = it }
            Toggle(t(R.string.peekable), peek) { peek = it }
            Toggle(t(R.string.timed_lock), commit != null) { commit = if (it) f.now else null }
            commit?.let { lock ->
                val time = lock.local(f.zone)
                ClockPick(time.toLocalDate().toString(), time.hour * 60 + time.minute) { m ->
                    val date = f.now.local(f.zone).toLocalDate()
                    commit = date.atMinute(m, f.zone).let { if (it < f.now) date.plusDays(1).atMinute(m, f.zone) else it }
                }
            }
            val updated = runCatching {
                rule.copy(
                    name = name, days = mask, start = start, end = end, smart = smart.toInt(),
                    profile = profile, waitMinutes = wait.toInt(), level = level, peekable = peek, commitAt = commit
                )
            }.getOrNull()
            if (updated == null) {
                Text(t(R.string.invalid))
            } else if (ScheduleEngine.windows(f.now, f.zone, listOf(updated)).any { a ->
                    f.windows.any { b -> a.rule.id != b.rule.id && a.start < b.end && b.start < a.end }
                }
            ) {
                Text(t(R.string.overlap))
            }
            Action(t(R.string.save), updated != null) {
                edit(f, f.config.copy(rules = rules.filterNot { it.id == rule.id } + updated!!))
                editing = null
            }
            if (rule in rules) {
                Action(t(R.string.delete)) {
                    edit(f, f.config.copy(rules = rules - rule))
                    editing = null
                }
            }
        }
    }
}

fun Ui.days() = t(R.string.day_names).split(" ")
