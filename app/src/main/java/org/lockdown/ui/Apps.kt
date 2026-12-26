@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

// Keep at most 96 128px ARGB icons (6 MiB) so the usual phone's full list scrolls and reopens without gaps.
private const val ICONS = 96
private val icons = android.util.LruCache<String, ImageBitmap>(ICONS)

// Reading every label takes seconds on a slow phone. Load once per package change in a scope that outlives
// the page, because a page-scoped load restarts each time the user leaves and returns.
private object Installed {
    var apps by mutableStateOf<List<App>?>(null)
    var key: String? = null
}

private fun loadIcon(c: android.content.Context, pkg: String, key: String): ImageBitmap? = icons.get(key)
    ?: runCatching { c.packageManager.getApplicationIcon(pkg).toBitmap(128, 128).asImageBitmap() }.getOrNull()?.also { icons.put(key, it) }

/** Call on the main thread. Does nothing when the list is current. */
fun Ui.loadApps(generation: Long) {
    val app = host.applicationContext
    val key = "$generation:" + host.resources.configuration.locales.toLanguageTags()
    if (Installed.key == key) return
    Installed.key = key
    scope.launch {
        val loaded = runCatching { Packages.apps(app) }.getOrNull()
        withContext(Dispatchers.Main) {
            if (Installed.key == key) {
                if (loaded == null) Installed.key = null else Installed.apps = loaded
            }
        }
        loaded.orEmpty().take(ICONS).forEach { loadIcon(app, it.pkg, "$generation:${it.pkg}") }
    }
}

@Composable
fun Ui.AppIcon(pkg: String, size: Int = 42, generation: Long = engine.packageRevision.value) {
    val key = "$generation:$pkg"
    var icon by remember(key) { mutableStateOf(icons.get(key)) }
    if (icon == null) {
        LaunchedEffect(key) { icon = withContext(Dispatchers.IO) { loadIcon(host, pkg, key) } }
    }
    Box(Modifier.size(size.dp)) {
        icon?.let { Image(it, null, Modifier.fillMaxSize()) }
    }
}

@Composable
fun Ui.installedApps(): List<App>? {
    val generation by engine.packageRevision.collectAsState()
    LaunchedEffect(generation) { loadApps(generation) }
    return Installed.apps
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
    var more by rememberSaveable { mutableStateOf(false) }
    val apps = installedApps()
    val generation by engine.packageRevision.collectAsState()
    val filters = t(R.string.filters).split(" ")
    fun allowed(pkg: String) = pkg in f.essential || BlockPolicy.allowed(pkg, selected, profiles, f.defaultBlocks)
    val showing = apps.orEmpty().filter {
        (it.label.contains(query, true) || it.pkg.contains(query, true)) && when (filter) {
            1 -> !allowed(it.pkg)
            2 -> allowed(it.pkg)
            3 -> !it.system
            4 -> it.system
            else -> true
        }
    }.let { if (reverse) it.reversed() else it }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 20.dp)) {
        item(contentType = "filters") {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Title(t(R.string.apps))
                Note(t(R.string.apps_hint))
                if (profiles.size > 1) Choices(profiles.keys.toList(), selected) { selected = it }
                OutlinedTextField(
                    query,
                    { query = it },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text(t(R.string.search)) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = if (query.isEmpty()) {
                        null
                    } else {
                        { IconButton({ query = "" }) { Icon(Icons.Default.Clear, t(R.string.cancel)) } }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large
                )
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                filters.forEachIndexed { i, label -> FilterChip(i == filter, { filter = i }, { Text(label) }) }
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton({ more = !more }) { Text(t(R.string.profiles)) }
                Spacer(Modifier.weight(1f))
                TextButton({ reverse = !reverse }) { Text(t(if (reverse) R.string.descending else R.string.ascending)) }
            }
            if (more) Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) { ProfileTools(f, selected, profile, ::save) }
            if (apps == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
            } else if (showing.isEmpty()) {
                Note(t(R.string.no_matches), Modifier.padding(20.dp))
            }
        }
        items(showing, key = { it.pkg }) { app ->
            val pkg = app.pkg
            val essential = pkg in f.essential
            val on = allowed(pkg)
            var detail by rememberSaveable { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !essential) { detail = !detail }.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AppIcon(pkg, generation = generation)
                Column(Modifier.weight(1f)) {
                    Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    val state = t(
                        when {
                            essential -> R.string.essential
                            on -> R.string.allowed_now
                            else -> R.string.blocked_now
                        }
                    )
                    val peek = f.options.budgets[pkg]?.let { t(R.string.budget) + " " + t(R.string.minutes, it) }
                    Text(
                        listOfNotNull(state, if (on && !essential && app.suggest) t(R.string.suggest) else null, peek).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    on,
                    { save(profile.copy(overrides = profile.overrides + (pkg to it))) },
                    enabled = !essential,
                    modifier = Modifier.semantics { contentDescription = app.label }
                )
            }
            if (detail && !essential) {
                Box(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp)) {
                    AppOptions(f, pkg) {
                        if (selected != "Default" && pkg in profile.overrides) {
                            TextButton({ save(profile.copy(overrides = profile.overrides - pkg)) }) { Text(t(R.string.reset_override)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Ui.ProfileTools(f: Frame, selected: String, profile: Profile, save: (Profile) -> Unit) {
    val profiles = f.config.profiles
    var new by remember { mutableStateOf("") }
    Group {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(t(R.string.new_profile), new) { new = it.trimStart() }
            Action(t(R.string.add_profile), new.isNotBlank() && new !in profiles) {
                edit(f, f.config.copy(profiles = profiles + (new to Profile())))
                new = ""
            }
            Section(selected + " · " + t(R.string.profile_strict))
        }
        Strictness(profile.level) { save(profile.copy(level = it)) }
        if (selected != "Default") Toggle(t(R.string.inherit), profile.inherit) { save(profile.copy(inherit = it)) }
    }
}

@Composable
private fun Ui.AppOptions(f: Frame, pkg: String, extra: @Composable () -> Unit) = Panel {
    val o = f.options
    var budget by remember { mutableStateOf((o.budgets[pkg] ?: 0).toString()) }
    var sites by remember { mutableStateOf(o.domains[pkg].orEmpty().joinToString()) }
    Note(pkg)
    NumberField(t(R.string.budget), budget, 0..1440, t(R.string.unit_min), hint = t(R.string.budget_hint)) { budget = it }
    if (pkg in Packages.browsers) Field(t(R.string.sites), sites, hint = t(R.string.sites_hint)) { sites = it }
    val domains = sites.split(",").map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
    val new = runCatching {
        val minutes = budget.toInt()
        o.copy(
            budgets = if (minutes == 0) o.budgets - pkg else o.budgets + (pkg to minutes),
            domains = if (domains.isEmpty()) o.domains - pkg else o.domains + (pkg to domains)
        )
    }.getOrNull()
    Action(t(R.string.save), new != null && new != o) { new?.let { edit(f, f.config.copy(options = it)) } }
    extra()
}
