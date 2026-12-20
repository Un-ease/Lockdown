package org.lockdown.service

import android.app.*
import android.content.*
import android.os.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.*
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
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        startForeground(1, Notices.status(this, null))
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
            while (isActive) {
                val f = coordinator.reconcile()
                delay(minOf(60000L, f.transition - f.now).coerceAtLeast(250))
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
    override fun onDestroy() {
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
        val result = goAsync()
        coordinator.scope.launch {
            try {
                val pkg = intent.data?.schemeSpecificPart
                val action = intent.action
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
                if (coordinator.store.get().onboard) {
                    runCatching { c.startForegroundService(Intent(c, Watch::class.java)) }
                        .onFailure { Notices.warn(c) }
                }
            } finally {
                result.finish()
            }
        }
    }
}
