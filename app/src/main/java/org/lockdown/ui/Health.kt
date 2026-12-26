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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import kotlinx.coroutines.*
import org.lockdown.R
import org.lockdown.admin.Admin
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.service.*

private data class Step(val label: String, val ok: Boolean, val fix: () -> Unit)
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
private fun Ui.Check(step: Step, f: Frame) = Panel {
    Text(
        (if (step.ok) "✓  " else "○  ") + step.label,
        color = if (step.ok) androidx.compose.ui.graphics.Color(0xff348753) else MaterialTheme.colorScheme.error
    )
    if (step.ok) {
        TextButton(step.fix) { Text(t(R.string.open_setting)) }
    } else {
        Action(t(R.string.open_setting)) { step.fix() }
    }
    if (step.label == t(R.string.autostart)) {
        Toggle(t(R.string.checked), f.s.autoStart) { checked ->
            runTask { engine.reconcile { it.s.copy(autoStart = checked) } }
        }
    }
}

@Composable
fun Ui.Health(f: Frame) = Page {
    Title(t(R.string.health))
    val list = steps(f)
    if (!list.first().ok) Text(t(R.string.restricted))
    list.take(5).sortedBy { it.ok }.forEach { Check(it, f) }
    Title(t(R.string.additional))
    list.drop(5).forEach { Check(it, f) }
}

@Composable
fun Ui.Onboarding(f: Frame) {
    val list = steps(f).take(5)
    var index by rememberSaveable { mutableIntStateOf(0) }
    if (route == "Owner") {
        BackHandler { go("Home") }
        Owner(f)
        return
    }
    BackHandler(enabled = index > 0) { index-- }
    Page {
        Title(t(R.string.app_name))
        Text(t(R.string.intro))
        LinearProgressIndicator({ (index + 1f) / (list.size + 1) }, Modifier.fillMaxWidth())
        if (index < list.size) {
            if (index == 0) Text(t(R.string.restricted))
            Check(list[index], f)
            Action(if (list[index].ok) t(R.string.next) else t(R.string.skip)) { index++ }
        } else {
            var morning by remember { mutableStateOf(false) }
            var work by remember { mutableStateOf(false) }
            Toggle(t(R.string.offer_morning), morning) { morning = it }
            Toggle(t(R.string.offer_work), work) { work = it }
            Action(t(R.string.finish)) {
                val rules = buildList {
                    if (morning) add(Rule("morning", t(R.string.morning)))
                    if (work) add(Rule("work", t(R.string.work_name), 31, 660, 1020))
                }
                edit(f, f.config.copy(rules = rules), true)
            }
        }
        if (index > 0) Action(t(R.string.previous)) { index-- }
    }
}
