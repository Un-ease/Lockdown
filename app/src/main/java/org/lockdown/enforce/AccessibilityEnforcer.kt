package org.lockdown.enforce

import javax.inject.Inject
import org.lockdown.service.Guard

class AccessibilityEnforcer @Inject constructor() : Enforcer {
    override suspend fun reconcile(frame: Frame) {
        Guard.instance?.refresh()
    }

    fun domainAllowed(value: String?, hosts: Set<String>): Boolean {
        val raw = value?.trim() ?: return false
        val uri = runCatching { java.net.URI(if ("://" in raw) raw else "https://$raw") }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme in setOf("http", "https") && hosts.any { host == it || host.endsWith(".$it") }
    }

    fun sensitive(pkg: String, screen: String) = (pkg == "com.android.settings" || "packageinstaller" in pkg || "permissioncontroller" in pkg) &&
        Regex(
            "accessibility|deviceadmin|notificationaccess|notificationlistener|installedappdetails|appinfo|uninstall|manageapplications|searchactivity|datetime|specialaccess|appdashboard|manageexternal",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(screen)
}
