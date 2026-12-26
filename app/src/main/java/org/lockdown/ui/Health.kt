@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package org.lockdown.ui

import android.Manifest
import android.app.*
import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.admin.Admin
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

private data class Step(val text: String, val ok: Boolean, val fix: () -> Unit) {
    val label get() = text.substringBefore("|")
    val detail get() = text.substringAfter("|", "")
}

// The first steps are needed for blocking to work reliably. The rest are optional.
private const val REQUIRED = 5

private val vendors = mapOf(
    "xiaomi" to "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
    "oppo" to "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
    "vivo" to "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
    "huawei" to "com.huawei.systemmanager/.startupmgr.ui.StartupNormalAppListActivity",
    "samsung" to "com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity",
    "oneplus" to "com.oneplus.security/.chainlaunch.view.ChainLaunchAppListActivity"
)

@Composable
private fun Ui.steps(f: Frame): List<Step> {
    val pkg = host.packageName
    val uri = Uri.parse("package:$pkg")
    val manager = host.getSystemService(NotificationManager::class.java)
    val owner = host.getSystemService(DevicePolicyManager::class.java)
    val usage = host.getSystemService(AppOpsManager::class.java)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    val vendor = Build.MANUFACTURER.lowercase()
    val vendorLink = vendors[vendor]?.let(ComponentName::unflattenFromString)
    fun open(intent: Intent) {
        runCatching { host.startActivity(intent) }.onFailure {
            runCatching { host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) }
                .onFailure { message(t(R.string.action_error)) }
        }
    }
    revision
    val connected by Guard.connectionState.collectAsState()
    return listOf(
        Step(t(R.string.a11y), connected) {
            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        Step(t(R.string.listener), Mute.connected) {
            open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        Step(
            t(R.string.battery),
            host.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(pkg)
        ) {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri))
        },
        Step(
            t(R.string.exact),
            Build.VERSION.SDK_INT < 31 || host.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        ) {
            if (Build.VERSION.SDK_INT >= 31) open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri))
        },
        Step(t(R.string.post), manager.areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33 && !manager.areNotificationsEnabled()) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
            }
        },
        Step(
            t(R.string.usage),
            usage.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg) == AppOpsManager.MODE_ALLOWED
        ) {
            open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, uri))
        },
        Step(t(R.string.dnd), manager.isNotificationPolicyAccessGranted) {
            open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        },
        Step(
            t(R.string.admin),
            owner.isAdminActive(ComponentName(host, Admin::class.java))
        ) {
            open(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(host, Admin::class.java)))
        },
        Step(t(R.string.owner), Packages.owner(host)) { go("Owner") },
        Step(t(R.string.overlay), Settings.canDrawOverlays(host)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
        },
        Step(
            t(R.string.autostart),
            f.s.autoStart
        ) { open(if (vendorLink != null) Intent().setComponent(vendorLink) else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) },
        Step(
            t(R.string.sms),
            host.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.SEND_SMS)
        }
    )
}

@Composable
private fun StepIcon(step: Step, needed: Boolean) = when {
    step.ok -> Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
    needed -> Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error)
    else -> Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Ui.Health(f: Frame) = Page {
    Title(t(R.string.health))
    val list = steps(f)
    val needed = list.take(REQUIRED)
    val broken = needed.count { !it.ok }
    Note(if (broken == 0) t(R.string.ready) else t(R.string.attention_count, broken, needed.size))
    Section(t(R.string.setup_heading))
    Group { needed.forEach { Item(it.label, it.detail, { StepIcon(it, true) }, it.fix) } }
    if (!needed.first().ok && Build.VERSION.SDK_INT >= 33) Note(t(R.string.restricted))
    Section(t(R.string.additional))
    Group { list.drop(REQUIRED).forEach { Item(it.label, it.detail, { StepIcon(it, false) }, it.fix) } }
    Group {
        // Android can't report the autostart setting, so the user confirms it.
        Toggle(t(R.string.checked), f.s.autoStart) { checked ->
            runTask { engine.reconcile { it.s.copy(autoStart = checked) } }
        }
    }
}

@Composable
fun Ui.Onboarding(f: Frame) {
    val list = steps(f).take(REQUIRED)
    var page by rememberSaveable { mutableIntStateOf(0) }
    if (route == "Owner") {
        BackHandler { go("Home") }
        Owner(f)
        return
    }
    BackHandler(enabled = page > 0) { page-- }
    Page {
        val step = list.getOrNull(page - 1)
        if (page > 0) LinearProgressIndicator({ page / (list.size + 1f) }, Modifier.fillMaxWidth())
        when {
            page == 0 -> {
                Surface(shape = MaterialTheme.shapes.extraLarge) {
                    Column(Modifier.fillMaxWidth().background(remember { nightSky() }).padding(top = 72.dp)) { Horizon(true, null) }
                }
                Title(t(R.string.welcome))
                Text(t(R.string.intro))
                Primary(t(R.string.get_started)) { page++ }
            }
            step != null -> {
                Title(step.label)
                Text(step.detail)
                if (page == 1 && !step.ok && Build.VERSION.SDK_INT >= 33) Note(t(R.string.restricted))
                if (step.ok) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StepIcon(step, true)
                        Text(t(R.string.allowed_now))
                    }
                    Primary(t(R.string.next)) { page++ }
                } else {
                    Primary(t(R.string.open_setting), onClick = step.fix)
                    TextButton({ page++ }, Modifier.fillMaxWidth()) { Text(t(R.string.skip)) }
                }
            }
            else -> FirstSchedules(f)
        }
        if (page > 0) TextButton({ page-- }, Modifier.fillMaxWidth()) { Text(t(R.string.previous)) }
    }
}

@Composable
private fun Ui.FirstSchedules(f: Frame) {
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val presets = remember { listOf(morning().copy(id = "morning"), workday().copy(id = "work")) }
    Title(t(R.string.schedule_heading))
    Text(t(R.string.schedule_note))
    Group {
        presets.forEach { rule ->
            Toggle(rule.name, rule.id in picked, dayNames(rule.days) + ", " + hours(rule)) {
                picked = if (it) picked + rule.id else picked - rule.id
            }
        }
    }
    Primary(t(R.string.finish)) { edit(f, f.config.copy(rules = presets.filter { it.id in picked }), true) }
}
