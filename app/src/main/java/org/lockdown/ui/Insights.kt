@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import org.lockdown.R
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

/** Keeps the longest period loaded from launch, so Stats opens filled and changing the period is instant. */
@Composable
fun Ui.PreloadInsights(f: Frame) {
    val start = f.now.local(f.zone).toLocalDate().minusDays(29).atMinute(0, f.zone)
    LaunchedEffect(store, start) { store.dao.insights(start).collect { insights = it } }
}

@Composable
fun Ui.Insights(f: Frame) {
    var period by rememberSaveable { mutableIntStateOf(1) }
    val days = listOf(1, 7, 30)[period]
    val today = f.now.local(f.zone).toLocalDate()
    val dates = List(days) { today.minusDays(days - 1L - it) }
    val start = dates.first().atMinute(0, f.zone)
    val events = insights
    Page {
        Title(t(R.string.stats))
        Segments(t(R.string.periods).split(" "), period) { period = it }
        if (events == null) return@Page
        val rows = events.filter { it.time >= start }
        val sessions = events.filter { it.kind == "session" }
        val focus = remember(events, f, days) {
            val spans = sessions.map { it.time - it.duration to it.time } + listOfNotNull(f.s.activeSince?.let { it to f.now })
            // Overnight blocks count toward each day they touch.
            dates.map { date ->
                val from = date.atMinute(0, f.zone)
                val to = date.plusDays(1).atMinute(0, f.zone)
                spans.sumOf { (a, b) -> (minOf(b, to) - maxOf(a, from)).coerceAtLeast(0) }
            }
        }
        if (rows.isEmpty() && focus.sum() == 0L) {
            Note(t(R.string.none_yet))
        } else {
            Summary(f, rows, focus.sum())
            Charts(f, dates, rows.filter { it.kind == "block" }, focus)
        }
        Streak(sessions.map { it.time.local(f.zone).toLocalDate() }.toSet(), streak(sessions), today)
        val passes = rows.filter { it.kind == "pass" }
        if (passes.isNotEmpty()) {
            Section(t(R.string.past_passes))
            passes.forEach { pass ->
                Column {
                    Text(pass.detail)
                    val scope = if (pass.pkg.isBlank()) t(R.string.everything) else appName(pass.pkg)
                    Note(scope + " · " + host.moment(pass.time, f.now, f.zone))
                }
            }
        }
    }
}

@Composable
private fun Ui.Summary(f: Frame, rows: List<Event>, focused: Long) {
    fun count(kind: String) = rows.count { it.kind == kind }
    val kept = count("adherent")
    val scheduled = kept + count("interrupted")
    val peeked = rows.filter { it.kind == "peek" }.sumOf { it.duration }
    val tiles = buildList {
        add(t(R.string.focused_time) to span(focused))
        add(t(R.string.attempts) to count("block").toString())
        add(t(R.string.save_time) to span(count("block") * f.options.savedMinutes * MIN))
        add(t(R.string.sessions_count) to count("session").toString())
        if (scheduled > 0) add(t(R.string.adherence) to "${kept * 100 / scheduled}%")
        if (peeked > 0) add(t(R.string.peek_total) to span(peeked))
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // An odd tile count gives the focused time a full row instead of leaving a hole at the end.
        val lead = tiles.size % 2
        (listOf(tiles.take(lead)).filter { it.isNotEmpty() } + tiles.drop(lead).chunked(2)).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { (label, value) ->
                    Surface(
                        Modifier.weight(1f).fillMaxHeight(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}) {
                            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                            Note(label)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Ui.Charts(f: Frame, dates: List<LocalDate>, blocks: List<Event>, focus: List<Long>) {
    val axis: @Composable () -> Unit = {
        val week = dates.size == 7
        Row(Modifier.fillMaxWidth()) {
            val labels = if (week) dates.map { days()[it.dayOfWeek.value - 1] } else listOf(0, 10, 20).map { host.day(dates[it]) }
            labels.forEach {
                Text(
                    it,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = if (week) TextAlign.Center else TextAlign.Start,
                    maxLines = 1
                )
            }
        }
    }
    if (dates.size > 1) {
        if (focus.any { it > 0 }) {
            Section(t(R.string.focus_daily))
            Bars(focus, { t(R.string.bar_focus, host.day(dates[it]), span(focus[it])) }, axis)
        }
        val counts = remember(blocks, dates) {
            val daily = blocks.groupingBy { it.time.local(f.zone).toLocalDate() }.eachCount()
            dates.map { (daily[it] ?: 0).toLong() }
        }
        if (blocks.isNotEmpty()) {
            Section(t(R.string.daily))
            Bars(counts, { t(R.string.bar_focus, host.day(dates[it]), counts[it].toString()) }, axis)
        }
    }
    if (blocks.isEmpty()) return
    val hourly = remember(blocks) {
        val counts = blocks.groupingBy { it.time.local(f.zone).hour }.eachCount()
        List(24) { (counts[it] ?: 0).toLong() }
    }
    Section(t(R.string.by_hour))
    Bars(hourly, { t(R.string.bar_focus, host.hour(it), hourly[it].toString()) }) { HourAxis() }
    Section(t(R.string.top))
    val top = remember(blocks) { blocks.groupingBy { it.pkg }.eachCount().entries.sortedByDescending { it.value }.take(5) }
    top.forEach { (pkg, count) ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AppIcon(pkg, 32)
            Text(appName(pkg), Modifier.weight(1f))
            Text(count.toString(), fontWeight = FontWeight.SemiBold)
        }
    }
}

/** A single-series bar chart. The caption names the largest bar until the user taps another one. */
@Composable
private fun Ui.Bars(values: List<Long>, describe: (Int) -> String, axis: @Composable () -> Unit) {
    var picked by remember(values) { mutableStateOf<Int?>(null) }
    val color = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.outlineVariant
    val most = values.max().coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Note(picked?.let(describe) ?: t(R.string.peak, describe(values.indexOf(values.max()))))
        val spoken = values.indices.filter { values[it] > 0 }.joinToString { describe(it) }
        Canvas(
            Modifier.fillMaxWidth().height(112.dp).semantics { contentDescription = spoken }.pointerInput(values) {
                detectTapGestures { point ->
                    val i = (point.x / size.width * values.size).toInt().coerceIn(values.indices)
                    picked = i.takeIf { it != picked }
                }
            }
        ) {
            val slot = size.width / values.size
            val width = (slot - 2.dp.toPx()).coerceAtMost(24.dp.toPx())
            val radius = CornerRadius(minOf(4.dp.toPx(), width / 2))
            values.forEachIndexed { i, value ->
                if (value == 0L) return@forEachIndexed
                val height = (size.height * value / most).coerceAtLeast(3.dp.toPx())
                val left = slot * i + (slot - width) / 2
                val bar = Path().apply {
                    addRoundRect(RoundRect(Rect(left, size.height - height, left + width, size.height), topLeft = radius, topRight = radius))
                }
                drawPath(bar, color, alpha = if (picked == null || picked == i) 1f else .4f)
            }
            drawLine(base, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }
        axis()
    }
}

@Composable
private fun Ui.Streak(focused: Set<LocalDate>, runs: Pair<Int, Int>, today: LocalDate) = Panel {
    val (current, longest) = runs
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t(R.string.streak, current), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Note(t(R.string.longest, longest))
    }
    val monday = today.minusDays(today.dayOfWeek.value - 1L).minusWeeks(4)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            days().forEach { Text(it.take(1), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall) }
        }
        repeat(5) { week ->
            Row {
                repeat(7) { day ->
                    val date = monday.plusDays(week * 7L + day)
                    val done = date in focused
                    val spoken = host.day(date) + ", " + t(if (done) R.string.focused_day else R.string.unfocused_day)
                    Box(Modifier.weight(1f), Alignment.Center) {
                        if (date <= today) {
                            Box(
                                Modifier.size(
                                    30.dp
                                ).background(if (done) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
                                    .clearAndSetSemantics { contentDescription = spoken },
                                Alignment.Center
                            ) {
                                Text(
                                    date.dayOfMonth.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (done) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
