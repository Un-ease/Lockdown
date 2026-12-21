package org.lockdown.service

import android.app.Notification
import android.service.notification.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch
import org.lockdown.data.Event
import org.lockdown.enforce.EnforcementCoordinator

@AndroidEntryPoint
class Mute : NotificationListenerService() {
    @Inject lateinit var coordinator: EnforcementCoordinator

    override fun onListenerConnected() {
        instance = this
        coordinator.sync()
        sweep()
    }

    fun sweep() {
        runCatching { activeNotifications?.forEach { onNotificationPosted(it) } }
    }

    override fun onListenerDisconnected() {
        instance = null
        coordinator.sync()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.packageName == packageName || !sbn.isClearable || sbn.isOngoing ||
            n.category in setOf(Notification.CATEGORY_CALL, Notification.CATEGORY_ALARM, Notification.CATEGORY_TRANSPORT) ||
            n.flags and (Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY) != 0
        ) {
            return
        }
        coordinator.scope.launch {
            val f = coordinator.frame.value ?: coordinator.reconcile()
            val decision = f.decision(sbn.packageName, allowPeek = false)
            if (!decision.blocked) return@launch
            runCatching { snoozeNotification(sbn.key, (decision.until!! - f.liveNow()).coerceAtLeast(1000)) }
                .onFailure { cancelNotification(sbn.key) }
            if (f.options.digest) {
                coordinator.store.dao.log(
                    Event(
                        "digest",
                        sbn.postTime,
                        sbn.packageName,
                        n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().take(160)
                    )
                )
            }
        }
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: Mute? = null
        val connected get() = instance != null
    }
}
