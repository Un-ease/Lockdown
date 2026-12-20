package org.lockdown.enforce

import android.app.NotificationManager
import android.app.NotificationManager.Policy
import android.content.Context
import org.lockdown.data.Store

suspend fun quiet(context: Context, store: Store, f: Frame) {
    val nm = context.getSystemService(NotificationManager::class.java)
    if (!nm.isNotificationPolicyAccessGranted) return
    val s = store.get()
    if (f.on && f.options.dnd && s.oldFilter == null) {
        val p = nm.notificationPolicy
        store.update {
            it.copy(
                oldFilter = nm.currentInterruptionFilter,
                oldPolicy = listOf(p.priorityCategories, p.priorityCallSenders, p.priorityMessageSenders, p.suppressedVisualEffects)
            )
        }
        val alarms = if (android.os.Build.VERSION.SDK_INT >= 28) Policy.PRIORITY_CATEGORY_ALARMS else 0
        nm.notificationPolicy = Policy(
            Policy.PRIORITY_CATEGORY_CALLS or alarms,
            Policy.PRIORITY_SENDERS_STARRED,
            Policy.PRIORITY_SENDERS_STARRED
        )
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
    } else if ((!f.on || !f.options.dnd) && s.oldFilter != null) {
        val p = s.oldPolicy
        nm.notificationPolicy = Policy(p[0], p[1], p[2], p[3])
        nm.setInterruptionFilter(s.oldFilter)
        store.update { it.copy(oldFilter = null, oldPolicy = emptyList()) }
    }
}
