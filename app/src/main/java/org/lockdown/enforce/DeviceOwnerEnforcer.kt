package org.lockdown.enforce

import android.app.admin.DevicePolicyManager
import android.content.*
import android.os.UserManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.lockdown.R
import org.lockdown.admin.Admin
import org.lockdown.data.Store
import org.lockdown.service.Guard

@Singleton
class DeviceOwnerEnforcer @Inject constructor(@param:ApplicationContext private val c: Context, private val store: Store) : Enforcer {
    private val admin = ComponentName(c, Admin::class.java)
    private val dpm get() = c.getSystemService(DevicePolicyManager::class.java)

    override suspend fun reconcile(frame: Frame) {
        if (!Packages.owner(c)) return
        val s = store.get()
        val restrictions = if (frame.on) frame.options.restrictions.intersect(keys) else emptySet()
        val targets = if (frame.on) {
            (Packages.apps(c).map { it.pkg } + s.hidden + s.suspended)
                .filter { pkg ->
                    frame.decision(pkg, allowPeek = Guard.connected).blocked &&
                        !(Guard.connected && pkg in Packages.browsers && !frame.options.domains[pkg].isNullOrEmpty())
                }.toSet()
        } else {
            emptySet()
        }
        val hide = if (frame.options.hide) {
            targets.filterTo(mutableSetOf()) {
                // Keep system components visible even when their launcher activities are suspended.
                runCatching { c.packageManager.getApplicationInfo(it, 0).flags and 1 == 0 }.getOrDefault(it in s.hidden)
            }
        } else {
            emptySet()
        }
        // Write the restoration journal before touching Android. All policy calls are idempotent.
        val identities = (hide - s.hidden).mapNotNull { pkg ->
            runCatching { pkg to c.packageManager.getPackageInfo(pkg, 0).firstInstallTime }.getOrNull()
        }.toMap()
        store.update {
            it.copy(
                suspended = it.suspended + targets,
                hidden = it.hidden + hide,
                applied = it.applied + restrictions,
                hiddenInstalls = it.hiddenInstalls + identities
            )
        }
        for (key in s.applied - restrictions) dpm.clearUserRestriction(admin, key)
        for (pkg in s.hidden - hide) {
            if (dpm.isApplicationHidden(admin, pkg)) check(dpm.setApplicationHidden(admin, pkg, false))
        }
        val restore = ((s.suspended + s.hidden) - targets).filter {
            c.packageManager.getLaunchIntentForPackage(it) != null ||
                runCatching { c.packageManager.getApplicationInfo(it, 0) }.isSuccess
        }
        val failed = if (restore.isEmpty()) {
            emptySet()
        } else {
            dpm.setPackagesSuspended(admin, restore.toTypedArray(), false).toSet()
        }
        val visible = targets - s.hidden.intersect(hide)
        val exempt = if (visible.isEmpty()) {
            emptySet()
        } else {
            dpm.setPackagesSuspended(admin, visible.toTypedArray(), true).toSet()
        }
        val hidden = hide.filterTo(mutableSetOf()) { dpm.isApplicationHidden(admin, it) || dpm.setApplicationHidden(admin, it, true) }
        dpm.setUninstallBlocked(admin, c.packageName, frame.on)
        if (frame.on) {
            dpm.setShortSupportMessage(admin, c.getString(R.string.suspended))
            for (key in restrictions) dpm.addUserRestriction(admin, key)
        }
        store.update { it.copy(suspended = (targets - exempt) + failed, hidden = hidden, applied = restrictions) }
        check(failed.isEmpty())
    }

    fun clear() {
        check(!dpm.isUninstallBlocked(admin, c.packageName))
        dpm.clearDeviceOwnerApp(c.packageName)
    }

    companion object {
        val keys = setOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_UNINSTALL_APPS,
            UserManager.DISALLOW_APPS_CONTROL,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES
        ) +
            (if (android.os.Build.VERSION.SDK_INT >= 28) setOf(UserManager.DISALLOW_USER_SWITCH) else emptySet())
    }
}
