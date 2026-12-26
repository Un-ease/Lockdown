@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

// Keep at most 48 128px ARGB icons (3 MiB) across lazy-list recycling.
private val icons = android.util.LruCache<String, ImageBitmap>(48)

@Composable
fun Ui.AppIcon(pkg: String, size: Int = 42, generation: Long = engine.packageRevision.value) {
    val key = "$generation:$pkg"
    var icon by remember(key) { mutableStateOf(icons.get(key)) }
    if (icon == null) {
        LaunchedEffect(key) {
            icon = withContext(Dispatchers.IO) {
                runCatching { host.packageManager.getApplicationIcon(pkg).toBitmap(128, 128).asImageBitmap() }
                    .getOrNull()?.also { icons.put(key, it) }
            }
        }
    }
    Box(Modifier.size(size.dp)) {
        icon?.let { Image(it, null, Modifier.fillMaxSize()) }
    }
}

@Composable
fun Ui.installedApps(): List<App>? {
    val generation by engine.packageRevision.collectAsState()
    val apps by produceState<List<App>?>(null, revision, generation) {
        value = withContext(Dispatchers.IO) { Packages.apps(host) }
    }
    return apps
}

@Composable
fun Ui.Apps(f: Frame) {
    val profiles = f.config.profiles
    var selected by rememberSaveable { mutableStateOf("Default") }
    val profile = profiles[selected] ?: profiles.getValue("Default")
    fun save(p: Profile) = edit(f, f.config.copy(profiles = profiles + (selected to p)))
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val apps = installedApps()
    val generation by engine.packageRevision.collectAsState()
    val filters = t(R.string.filters).split(" ")
    fun allowed(pkg: String) = pkg in f.essential || BlockPolicy.allowed(pkg, selected, profiles, f.defaultBlocks)
    val showing = apps.orEmpty().filter {
        (it.label.contains(query, true) || it.pkg.contains(query, true)) && when (filter) {
            1 -> allowed(it.pkg)
            2 -> !allowed(it.pkg)
            3 -> it.system
            4 -> !it.system
            else -> true
        }
    }.let { if (reverse) it.reversed() else it }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(contentType = "filters") {
            Title(t(R.string.apps))
            Text(t(R.string.apps_hint), style = MaterialTheme.typography.bodyMedium)
            Field(t(R.string.search), query) { query = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ more = !more }) { Text(t(R.string.profiles)) }
                Spacer(Modifier.weight(1f))
                TextButton({ reverse = !reverse }) { Text(t(if (reverse) R.string.descending else R.string.ascending)) }
            }
            if (profiles.size > 1) Choices(profiles.keys.toList(), selected) { selected = it }
            if (more) {
                Panel {
                    var new by remember { mutableStateOf("") }
                    Field(t(R.string.new_profile), new) { new = it.trimStart() }
                    Action(t(R.string.add_profile), new.isNotBlank() && new !in profiles) {
                        edit(f, f.config.copy(profiles = profiles + (new to Profile())))
                        new = ""
                    }
                    if (selected != "Default") Toggle(t(R.string.inherit), profile.inherit) { save(profile.copy(inherit = it)) }
                    Strictness(profile.level) { save(profile.copy(level = it)) }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                filters.forEachIndexed { i, label -> FilterChip(i == filter, { filter = i }, { Text(label) }) }
            }
            if (apps == null) {
                LinearProgressIndicator()
            } else if (showing.isEmpty()) {
                Text(t(R.string.empty))
            }
        }
        items(showing, key = { it.pkg }) { app ->
            val pkg = app.pkg
            val essential = pkg in f.essential
            var detail by remember { mutableStateOf(false) }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg, generation = generation)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).clickable { detail = !detail }.padding(vertical = 12.dp)) {
                        Text(app.label, fontWeight = FontWeight.Medium)
                        Text(
                            if (essential) {
                                t(R.string.essential)
                            } else if (app.suggest) {
                                t(R.string.suggest)
                            } else {
                                pkg
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        allowed(pkg),
                        { save(profile.copy(overrides = profile.overrides + (pkg to it))) },
                        enabled = !essential,
                        modifier = Modifier.semantics { contentDescription = app.label }
                    )
                }
                if (detail && !essential) {
                    Panel {
                        Text(pkg)
                        if (selected != "Default") Action(t(R.string.reset_override)) { save(profile.copy(overrides = profile.overrides - pkg)) }
                        val o = f.options
                        var budget by remember { mutableStateOf((o.budgets[pkg] ?: 0).toString()) }
                        var sites by remember { mutableStateOf(o.domains[pkg].orEmpty().joinToString()) }
                        Field(t(R.string.budget), budget) { budget = it }
                        if (pkg in Packages.browsers) Field(t(R.string.sites), sites) { sites = it }
                        Action(t(R.string.save), budget.toIntOrNull() in 0..1440) {
                            val domains = sites.split(",").map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
                            val new = runCatching {
                                o.copy(
                                    budgets = if (budget.toInt() == 0) o.budgets - pkg else o.budgets + (pkg to budget.toInt()),
                                    domains = o.domains + (pkg to domains)
                                )
                            }.getOrNull()
                            if (new != null) edit(f, f.config.copy(options = new)) else message(t(R.string.action_error))
                        }
                    }
                }
            }
        }
    }
}
