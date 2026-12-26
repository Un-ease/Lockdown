@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.util.UUID
import org.lockdown.R
import org.lockdown.core.schedule.*
import org.lockdown.enforce.*
import org.lockdown.service.*

private const val WEEKDAYS = 31
private const val WEEKENDS = 96
private const val EVERY_DAY = 127

fun Ui.days() = t(R.string.day_names).split(" ")
fun Ui.levels() = t(R.string.levels).split("|")
internal fun Ui.morning() = Rule(UUID.randomUUID().toString(), t(R.string.morning))
internal fun Ui.workday(name: String = t(R.string.work_name)) = Rule(UUID.randomUUID().toString(), name, WEEKDAYS, 660, 1020)

internal fun Ui.hours(rule: Rule): String {
    val range = host.clock(rule.start) + " – " + host.clock(rule.end)
    return if (rule.end < rule.start) t(R.string.next_day, range) else range
}

internal fun Ui.dayNames(mask: Int) = when (mask) {
    EVERY_DAY -> t(R.string.every_day)
    WEEKDAYS -> t(R.string.weekdays)
    WEEKENDS -> t(R.string.weekends)
    else -> days().filterIndexed { i, _ -> mask and (1 shl i) != 0 }.joinToString()
}

@Composable
fun Ui.ClockPick(label: String, value: Int, modifier: Modifier = Modifier, change: (Int) -> Unit) {
    val pick = {
        android.app.TimePickerDialog(
            host,
            { _, h, m -> change(h * 60 + m) },
            value / 60,
            value % 60,
            android.text.format.DateFormat.is24HourFormat(host)
        ).show()
    }
    Surface(pick, modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(host.clock(value), style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
fun Ui.Strictness(level: Level, change: (Level) -> Unit) {
    val notes = listOf(R.string.relaxed_note, R.string.wait_note, R.string.type_note, R.string.locked_note)
    levels().forEachIndexed { i, label -> Option(label, t(notes[i]), level.ordinal == i) { change(Level.entries[i]) } }
}

@Composable
fun Ui.Schedules(f: Frame) {
    val rule = editing
    if (rule == null) ScheduleList(f) else key(rule.id) { ScheduleEditor(f, rule) }
}

@Composable
private fun Ui.ScheduleList(f: Frame) = Page {
    val rules = f.config.rules
    Row(verticalAlignment = Alignment.CenterVertically) {
        Title(t(R.string.schedules), Modifier.weight(1f))
        FilledTonalButton({ editing = workday(t(R.string.focus)) }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
            Icon(Icons.Default.Add, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(t(R.string.add_schedule))
        }
    }
    if (rules.isEmpty()) {
        Note(t(R.string.schedules_empty))
        Group {
            for (preset in listOf(morning(), workday())) {
                Item(preset.name, dayNames(preset.days) + ", " + hours(preset)) { editing = preset }
            }
        }
        return@Page
    }
    rules.forEach { rule -> RuleCard(f, rule) }
    Section(t(R.string.timeline))
    Timeline(f)
}

@Composable
private fun Ui.RuleCard(f: Frame, rule: Rule) {
    val faded = if (rule.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        { editing = rule },
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(rule.name, color = faded, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(hours(rule), color = faded)
                val extras = listOfNotNull(
                    dayNames(rule.days),
                    rule.profile.takeIf { it != "Default" },
                    levels()[rule.level.ordinal].takeIf { rule.level != Level.Relaxed }
                )
                Note(extras.joinToString(" · "))
            }
            Switch(
                rule.enabled,
                { enabled -> edit(f, f.config.copy(rules = f.config.rules.map { if (it.id == rule.id) rule.copy(enabled = enabled) else it })) },
                Modifier.semantics { contentDescription = rule.name }
            )
        }
    }
}

/** One 24 hour track per day, so gaps and overlaps are visible at a glance. */
@Composable
private fun Ui.Timeline(f: Frame) {
    val ranges = remember(f) { ScheduleEngine.merge(f.windows) }
    val today = f.now.local(f.zone).toLocalDate()
    val block = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val marker = MaterialTheme.colorScheme.onSurface
    val halo = MaterialTheme.colorScheme.surface
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(7) { i ->
            val date = today.plusDays(i.toLong())
            val start = date.atMinute(0, f.zone)
            val end = date.plusDays(1).atMinute(0, f.zone)
            val parts = ranges.filter { it.first < end && it.last >= start }.map { maxOf(it.first, start) to minOf(it.last + 1, end) }
            val spoken = parts.joinToString { host.clock(it.first, f.zone) + " – " + host.clock(it.second, f.zone) }
            Row(
                Modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically
            ) {
                DayLabel(date, today)
                Canvas(Modifier.weight(1f).height(16.dp).clip(MaterialTheme.shapes.extraSmall)) {
                    drawRect(track)
                    fun x(t: Long) = size.width * (t - start) / (end - start)
                    for ((from, to) in parts) drawRect(block, Offset(x(from), 0f), Size(x(to) - x(from), size.height))
                    if (i == 0) {
                        drawRect(halo, Offset(x(f.now) - 3.dp.toPx(), 0f), Size(6.dp.toPx(), size.height))
                        drawRect(marker, Offset(x(f.now) - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
                    }
                }
            }
        }
        Row(Modifier.padding(start = 64.dp)) { HourAxis() }
    }
}

@Composable
internal fun Ui.HourAxis() = Row(Modifier.fillMaxWidth()) {
    for (hour in listOf(0, 6, 12, 18)) {
        Text(
            host.hour(hour),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Ui.DayLabel(date: LocalDate, today: LocalDate) = Text(
    if (date == today) t(R.string.periods).split(" ").first() else days()[date.dayOfWeek.value - 1] + " " + date.dayOfMonth,
    Modifier.width(64.dp),
    style = MaterialTheme.typography.labelMedium
)

@Composable
private fun Ui.ScheduleEditor(f: Frame, rule: Rule) {
    val rules = f.config.rules
    val existing = rules.any { it.id == rule.id }
    var name by remember { mutableStateOf(rule.name) }
    var mask by remember { mutableIntStateOf(rule.days) }
    var start by remember { mutableIntStateOf(rule.start) }
    var end by remember { mutableIntStateOf(rule.end) }
    var profile by remember { mutableStateOf(rule.profile) }
    var smart by remember { mutableStateOf(rule.smart.takeIf { it > 0 }?.toString() ?: "60") }
    var isSmart by remember { mutableStateOf(rule.smart > 0) }
    var wait by remember { mutableStateOf(rule.waitMinutes.toString()) }
    var level by remember { mutableStateOf(rule.level) }
    var peek by remember { mutableStateOf(rule.peekable) }
    var commit by remember { mutableStateOf(rule.commitAt) }
    val updated = runCatching {
        rule.copy(
            name = name.trim(), days = mask, start = start, end = end, smart = if (isSmart) smart.toInt().also { require(it > 0) } else 0,
            profile = profile, waitMinutes = wait.toInt(), level = level, peekable = peek, commitAt = commit
        )
    }.getOrNull()
    BackHandler { editing = null }
    Column {
        Row(Modifier.padding(start = 8.dp, end = 20.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ editing = null }) { Icon(Icons.Default.Close, t(R.string.cancel)) }
            Text(
                t(if (existing) R.string.edit else R.string.schedule_new),
                Modifier.weight(1f).padding(start = 4.dp),
                style = MaterialTheme.typography.titleLarge
            )
            Button(
                {
                    updated?.let { new ->
                        edit(f, f.config.copy(rules = if (existing) rules.map { if (it.id == new.id) new else it } else rules + new))
                        editing = null
                    }
                },
                enabled = updated != null
            ) { Text(t(R.string.save)) }
        }
        Page {
            val problem = when {
                updated != null -> null
                name.isBlank() -> R.string.need_name
                mask == 0 -> R.string.need_days
                start == end -> R.string.need_times
                else -> R.string.need_numbers
            }
            if (problem != null) Text(t(problem), color = MaterialTheme.colorScheme.error)
            Field(t(R.string.name), name) { name = it }
            Section(t(R.string.section_days))
            DayPicker(mask) { mask = it }
            Section(t(R.string.section_time))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ClockPick(t(R.string.start), start, Modifier.weight(1f)) { start = it }
                ClockPick(t(R.string.end), end, Modifier.weight(1f)) { end = it }
            }
            if (start > end) Note(t(R.string.overnight))
            val overlaps = remember(updated, f) {
                updated != null && ScheduleEngine.windows(f.now, f.zone, listOf(updated)).any { a ->
                    f.windows.any { b -> a.rule.id != b.rule.id && a.start < b.end && b.start < a.end }
                }
            }
            if (overlaps) Note(t(R.string.overlap))
            if (f.config.profiles.size > 1) {
                Section(t(R.string.section_apps))
                Choices(f.config.profiles.keys.toList(), profile) { profile = it }
            }
            Section(t(R.string.section_strict))
            Group {
                Strictness(level) { level = it }
                if (level == Level.Cooldown) {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        NumberField(t(R.string.cooldown), wait, 1..1440, t(R.string.unit_min)) { wait = it }
                    }
                }
            }
            Section(t(R.string.section_more))
            Group {
                Toggle(t(R.string.smart_toggle), isSmart, t(R.string.smart_hint)) { isSmart = it }
                if (isSmart) {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        NumberField(t(R.string.smart), smart, 1..720, t(R.string.unit_min)) { smart = it }
                    }
                }
                Toggle(t(R.string.peekable), peek, t(R.string.peekable_hint)) { peek = it }
                Toggle(t(R.string.timed_lock), commit != null, t(R.string.timed_lock_hint)) { commit = if (it) f.now else null }
                commit?.let { lock ->
                    val time = lock.local(f.zone)
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        ClockPick(host.day(time.toLocalDate()), time.hour * 60 + time.minute, Modifier.fillMaxWidth()) { m ->
                            val date = f.now.local(f.zone).toLocalDate()
                            commit = date.atMinute(m, f.zone).let { if (it < f.now) date.plusDays(1).atMinute(m, f.zone) else it }
                        }
                    }
                }
            }
            if (existing) {
                TextButton(
                    {
                        edit(f, f.config.copy(rules = rules.filterNot { it.id == rule.id }))
                        editing = null
                    },
                    Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(t(R.string.delete)) }
            }
        }
    }
}

@Composable
private fun Ui.DayPicker(mask: Int, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        days().forEachIndexed { i, day ->
            val bit = 1 shl i
            val on = mask and bit != 0
            FilledIconToggleButton(
                on,
                { change(mask xor bit) },
                Modifier.weight(1f).height(44.dp).semantics { contentDescription = day },
                shape = MaterialTheme.shapes.medium
            ) { Text(day.take(1), style = MaterialTheme.typography.labelLarge) }
        }
    }
}
