@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

@Composable
fun Ui.Insights(f: Frame) {
    val windows = t(R.string.periods).split(" ")
    var period by remember { mutableIntStateOf(0) }
    val days = listOf(1, 7, 30)[period]
    val today = f.now.local(f.zone).toLocalDate()
    val first = today.minusDays(days - 1L)
    val start = first.atMinute(0, f.zone)
    val events by remember(store, start) { store.dao.insights(start) }.collectAsState(emptyList())
    val rows = events.filter { it.time >= start }
    val blocks = rows.filter { it.kind == "block" }
    val sessions = rows.filter { it.kind == "session" }
    val passes = rows.filter { it.kind == "pass" }
    val peeks = rows.filter { it.kind == "peek" }
    val complete = rows.count { it.kind == "adherent" }
    val scheduled = complete + rows.count { it.kind == "interrupted" }
    val (current, longest) = streak(events)
    val active = f.s.activeSince?.let { f.now - maxOf(it, start) } ?: 0L
    val duration = sessions.sumOf { minOf(it.duration, it.time - start) } + active
    val daily = blocks.groupingBy { it.time.local(f.zone).toLocalDate() }.eachCount()
    val hourly = blocks.groupingBy { it.time.local(f.zone).hour }.eachCount()
    val calendar = events.filter { it.kind == "session" }.map { it.time.local(f.zone).toLocalDate() }.toSet()
    val color = MaterialTheme.colorScheme.primary
    Page {
        Title(t(R.string.stats))
        Choices(windows, windows[period]) { period = windows.indexOf(it) }
        Panel {
            Text(t(R.string.summary_counts, blocks.size, passes.size, peeks.map { it.pkg to it.time.local(f.zone).toLocalDate() }.distinct().size))
            Text(t(R.string.focus_minutes, duration / MIN, sessions.size))
            Text(t(R.string.save_time, blocks.size * f.options.savedMinutes))
            Text(t(R.string.peek_time, peeks.sumOf { it.duration } / 1000))
            if (scheduled > 0) Text(t(R.string.adherence, complete * 100 / scheduled))
        }
        if (rows.isEmpty()) Text(t(R.string.empty))
        Title(t(R.string.daily))
        val counts = List(days) { daily[first.plusDays(it.toLong())] ?: 0 }
        Canvas(Modifier.fillMaxWidth().height(124.dp).semantics { contentDescription = counts.joinToString() }) {
            val width = size.width / days
            counts.forEachIndexed { i, count ->
                val h = size.height * count / maxOf(1, counts.max())
                drawRoundRect(color, Offset(width * i, size.height - h), Size(width * .82f, h), CornerRadius(6f))
            }
        }
        Text("$first → $today")
        Title(t(R.string.by_hour))
        FlowRow {
            for (hour in 0..23) {
                val count = hourly[hour] ?: 0
                val alpha = .06f + .42f * count / maxOf(1, hourly.values.maxOrNull() ?: 0)
                Text("%02d · %d".format(hour, count), Modifier.padding(2.dp).background(color.copy(alpha)).padding(8.dp))
            }
        }
        Title(t(R.string.top))
        blocks.groupingBy { it.pkg }.eachCount().entries.sortedByDescending { it.value }.take(10).forEach {
            Text(it.key + " · " + it.value)
        }
        Panel {
            Title(t(R.string.streak, current))
            Text(t(R.string.longest, longest))
            listOf(3, 7, 14, 30, 60, 100).lastOrNull { longest >= it }?.let { Text(t(R.string.milestone, it)) }
            FlowRow {
                repeat(30) {
                    val date = today.minusDays(29L - it)
                    Text(
                        date.dayOfMonth.toString(),
                        Modifier.padding(3.dp).background(color.copy(if (date in calendar) .45f else .04f))
                            .padding(6.dp).semantics { contentDescription = "$date · ${date in calendar}" }
                    )
                }
            }
        }
        if (passes.isNotEmpty()) Title(t(R.string.past_passes))
        passes.forEach { Text(it.time.hm(f.zone) + " · " + it.pkg + " · " + it.detail) }
    }
}
