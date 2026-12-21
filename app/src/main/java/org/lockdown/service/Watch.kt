package org.lockdown.service

import android.app.*
import android.content.*
import android.os.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import org.lockdown.core.schedule.MIN
import org.lockdown.enforce.EnforcementCoordinator

@AndroidEntryPoint
class Watch : Service() {
    @Inject lateinit var coordinator: EnforcementCoordinator
    private val live = Tick()
    private val installs = Tick()
    private val wake = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == "com.android.deskclock.ALARM_DISMISS") coordinator.scope.launch { coordinator.reconcile(wake = true) }
        }
    }
    private var job: Job? = null
    companion object {
        @Volatile var running = false
            private set
    }
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        running = true
        startForeground(1, Notices.status(this, coordinator.frame.value))
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(live, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(live, filter)
        }
        val packages = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installs, packages, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(installs, packages)
        }
        val dismiss = IntentFilter("com.android.deskclock.ALARM_DISMISS")
        androidx.core.content.ContextCompat.registerReceiver(this, wake, dismiss, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        job = coordinator.scope.launch {
            if (coordinator.frame.value == null) coordinator.sync()
            coordinator.frame.filterNotNull().collectLatest { f ->
                val awake = getSystemService(PowerManager::class.java)
                if (f.on && getSystemService(UserManager::class.java).isUserUnlocked && widgetPinned(this@Watch)) {
                    while (awake.isInteractive && f.transition - f.liveNow() > MIN) {
                        delay(MIN)
                        if (awake.isInteractive) runCatching { updateWidget(this@Watch, f) }
                    }
                }
                // Backup for an inexact or deferred alarm while the CPU is already awake.
                delay((f.transition - f.liveNow()).coerceAtLeast(0) + 500)
                if (coordinator.frame.value === f) coordinator.sync()
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
    override fun onDestroy() {
        running = false
        job?.cancel()
        unregisterReceiver(live)
        unregisterReceiver(installs)
        unregisterReceiver(wake)
        super.onDestroy()
    }
}

@AndroidEntryPoint
class Tick : BroadcastReceiver() {
    @Inject lateinit var coordinator: EnforcementCoordinator
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_SCREEN_OFF) {
            Guard.instance?.refresh()
            return
        }
        val result = goAsync()
        coordinator.scope.launch {
            try {
                val pkg = intent.data?.schemeSpecificPart
                val action = intent.action
                if (pkg != null && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) coordinator.packageRevision.value++
                if (pkg != null && action in listOf(Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED) &&
                    !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                ) {
                    coordinator.packageChange(pkg, action == Intent.ACTION_PACKAGE_ADDED)
                } else if (action == "focus30") {
                    coordinator.focus(30)
                } else if (action == "quick" && coordinator.store.get().onboard) {
                    coordinator.focus(coordinator.store.get().config.options.quick)
                } else {
                    coordinator.reconcile(
                        wake = action == Intent.ACTION_USER_PRESENT ||
                            action == "com.android.deskclock.ALARM_DISMISS"
                    )
                }
                if (!Watch.running && coordinator.store.get().onboard) {
                    runCatching { c.startForegroundService(Intent(c, Watch::class.java)) }
                        .onFailure { Notices.warn(c) }
                }
            } finally {
                result.finish()
            }
        }
    }
}
