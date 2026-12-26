package org.lockdown.enforce

import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.*
import android.provider.*
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import org.lockdown.core.policy.BlockPolicy

data class App(val pkg: String, val label: String, val system: Boolean, val suggest: Boolean)

object Packages {
    val browsers = mapOf(
        "com.android.chrome" to "url_bar",
        "com.brave.browser" to "url_bar",
        "org.mozilla.firefox" to "mozac_browser_toolbar_url_view",
        "com.microsoft.emmx" to "url_bar",
        "com.sec.android.app.sbrowser" to "location_bar_edit_text"
    )
    private val essentials = setOf(
        "android", "com.google.android.gms", "com.google.android.gsf", "com.android.systemui", "com.android.phone",
        "com.android.server.telecom", "com.android.settings", "com.android.emergency",
        "com.google.android.apps.safetyhub", "com.android.incallui", "com.samsung.android.incallui",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.google.android.packageinstaller", "com.android.packageinstaller", "com.samsung.android.packageinstaller"
    )
    fun defaultBlocks(c: Context): Set<String> = buildSet {
        addAll(BlockPolicy.commonBlocks)
        val pm = c.packageManager
        val web = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.invalid/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES
        val webApps = pm.queryIntentActivities(web, flags or PackageManager.GET_RESOLVED_FILTER or PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.filter?.countDataAuthorities() == 0 }
            .mapTo(mutableSetOf()) { it.activityInfo.packageName }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, flags)
            .filter { it.activityInfo.packageName in webApps || it.activityInfo.applicationInfo.category == ApplicationInfo.CATEGORY_SOCIAL }
            .mapTo(this) { it.activityInfo.packageName }
    }

    private val distraction =
        Regex(
            "instagram|twitter|facebook|snapchat|tiktok|reddit|youtube|netflix|discord|pinterest|browser|game|twitch|whatsapp|telegram|musically|linkedin|chrome|firefox|brave",
            RegexOption.IGNORE_CASE
        )

    fun essential(c: Context) = buildSet {
        addAll(essentials)
        add(c.packageName)
        val telecom = c.getSystemService(TelecomManager::class.java)
        telecom.defaultDialerPackage?.let { add(it) }
        if (android.os.Build.VERSION.SDK_INT >= 29) telecom.systemDialerPackage?.let { add(it) }
        Telephony.Sms.getDefaultSmsPackage(c)?.let { add(it) }
        c.getSystemService(InputMethodManager::class.java).enabledInputMethodList.forEach { add(it.packageName) }
        val pm = c.packageManager
        listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            Intent(Intent.ACTION_DIAL),
            Intent(Settings.ACTION_SETTINGS),
            Intent(Intent.ACTION_INSTALL_PACKAGE, android.net.Uri.parse("content://local/file.apk")),
            Intent("android.intent.action.EMERGENCY_DIAL")
        ).forEach {
            pm.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.let { p -> add(p) }
        }
    }

    fun launchable(c: Context) = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .mapTo(mutableSetOf()) { it.activityInfo.packageName }

    fun apps(c: Context): List<App> {
        val pm = c.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }.map {
                val info = it.activityInfo.applicationInfo
                val pkg = info.packageName
                val label = it.loadLabel(pm).toString()
                App(
                    pkg,
                    label,
                    info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    info.category in setOf(
                        ApplicationInfo.CATEGORY_GAME,
                        ApplicationInfo.CATEGORY_SOCIAL,
                        ApplicationInfo.CATEGORY_VIDEO
                    ) || distraction.containsMatchIn("$pkg $label") || pkg in browsers
                )
            }.sortedBy { it.label.lowercase() }
    }

    fun label(c: Context, pkg: String): String =
        runCatching { c.packageManager.getApplicationInfo(pkg, 0).loadLabel(c.packageManager).toString() }.getOrDefault(pkg)

    fun owner(c: Context) = c.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(c.packageName)
}
