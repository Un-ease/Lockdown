package org.lockdown.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.*
import android.view.accessibility.*
import dagger.hilt.android.AndroidEntryPoint
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.lockdown.data.Event
import org.lockdown.enforce.*

@AndroidEntryPoint
class Guard : AccessibilityService() {
    @Inject lateinit var coordinator: EnforcementCoordinator

    @Inject lateinit var soft: AccessibilityEnforcer
    private val handler = Handler(Looper.getMainLooper())
    private var last = 0L
    private var subscribed = -1
    private var verifyAt = 0L
    private var screen = ""
    private var current = ""
    private var lastPeeks: Set<String>? = null
    private var observer: kotlinx.coroutines.Job? = null
    private val observations = Channel<Set<String>>(Channel.UNLIMITED)
    private val queued = AtomicBoolean()
    private val scan = Runnable {
        queued.set(false)
        if (instance === this) inspect()
    }
    private val followUp = Runnable { refresh() }
    private val fallback = Runnable { refresh() }
    fun refresh() {
        // Do not push a pending scan back on every incoming event.
        if (queued.compareAndSet(false, true)) handler.post(scan)
    }

    override fun onServiceConnected() {
        subscribed = -1
        instance = this
        connection.value = true
        refresh()
        observer?.cancel()
        observer = coordinator.scope.launch {
            for (packages in observations) coordinator.reconcile(visiblePeeks = packages)
        }
        coordinator.sync()
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    private fun disconnect() {
        handler.removeCallbacksAndMessages(null)
        queued.set(false)
        observer?.cancel()
        if (instance !== this) return
        instance = null
        connection.value = false
        coordinator.sync()
    }

    override fun onDestroy() {
        disconnect()
        observations.close()
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val f = coordinator.frame.value ?: return
        if (!f.on) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            f.options.domains[event.packageName?.toString()].isNullOrEmpty()
        ) {
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            screen = event.className?.toString().orEmpty()
            current = event.packageName?.toString().orEmpty()
            // Android can report a switch before the new window has a root.
            handler.removeCallbacks(followUp)
            handler.postDelayed(followUp, 250)
        }
        refresh()
    }

    private fun inspect() {
        val f = coordinator.frame.value ?: return
        handler.removeCallbacks(fallback)
        val awake = f.on && getSystemService(PowerManager::class.java).isInteractive
        if (awake) handler.postDelayed(fallback, 3000)
        val events = if (!f.on) {
            0
        } else {
            val content = if (f.options.domains.values.any { it.isNotEmpty() }) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED or content
        }
        val now = SystemClock.elapsedRealtime()
        // A bound service can lose its event mask without another onServiceConnected.
        if (subscribed != events || (awake && now >= verifyAt)) {
            val info = serviceInfo
            if (info == null) {
                subscribed = -1
                connection.value = false
                return
            }
            if (info.eventTypes != events) {
                info.eventTypes = events
                serviceInfo = info
            }
            subscribed = events
            verifyAt = now + 3000
            connection.value = true
        }
        val peeking = mutableSetOf<String>()
        if (awake) inspectWindows(f, peeking)
        if (peeking != lastPeeks) {
            if (lastPeeks != null || peeking != f.s.peeking) observations.trySend(peeking)
            lastPeeks = peeking
        }
    }

    private fun inspectWindows(f: Frame, peeking: MutableSet<String>) {
        val elapsed = SystemClock.elapsedRealtime()
        val interactive = windows
        if (interactive.any { it.isActive && it.type == AccessibilityWindowInfo.TYPE_SYSTEM && it.root?.packageName == "com.android.systemui" }) return
        val roots = interactive.filter {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                (it.isActive || it.isFocused || it.isInPictureInPictureMode || it.isInMultiWindow())
        }
            .mapNotNull { it.root }.ifEmpty { listOfNotNull(rootInActiveWindow) }
        if (current == packageName && roots.any { it.packageName == packageName }) return
        for (root in roots) {
            val pkg = root.packageName?.toString() ?: continue
            if (pkg == packageName) continue
            val id = Packages.browsers[pkg]
            val domains = f.options.domains[pkg].orEmpty()
            val allowed = id != null && domains.isNotEmpty() && soft.domainAllowed(
                root.findAccessibilityNodeInfosByViewId("$pkg:id/$id").firstOrNull()?.text?.toString(),
                domains
            )
            val decision = f.decision(pkg, allowed)
            val settings = pkg == "com.android.settings" || "packageinstaller" in pkg || "permissioncontroller" in pkg
            val ownDetails = settings && root.findAccessibilityNodeInfosByText(getString(org.lockdown.R.string.app_name)).isNotEmpty() &&
                getString(org.lockdown.R.string.sensitive_actions).split("|").any {
                    root.findAccessibilityNodeInfosByText(it).isNotEmpty()
                }
            val sensitive = f.options.protect && (ownDetails || (current == pkg && soft.sensitive(pkg, screen)))
            if (decision.blocked || sensitive) {
                if (elapsed - last < 1200) {
                    handler.removeCallbacks(followUp)
                    handler.postDelayed(followUp, 1200 - (elapsed - last))
                    return
                }
                last = elapsed
                coordinator.scope.launch { coordinator.store.dao.log(Event("block", System.currentTimeMillis(), pkg)) }
                performGlobalAction(GLOBAL_ACTION_HOME)
                handler.postDelayed({
                    val latest = coordinator.frame.value ?: return@postDelayed
                    if (!latest.on || (!latest.decision(pkg).blocked && !(sensitive && latest.options.protect))) return@postDelayed
                    startActivity(
                        Intent().setClassName(this, "org.lockdown.ui.BlockScreen")
                            .putExtra("pkg", pkg).putExtra("protected", sensitive)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                    )
                }, 180)
                return
            }
            if (decision.peek) peeking.add(pkg)
        }
    }

    private fun AccessibilityWindowInfo.isInMultiWindow(): Boolean {
        val rect = android.graphics.Rect()
        getBoundsInScreen(rect)
        return rect.width() < resources.displayMetrics.widthPixels * .9 ||
            rect.height() < resources.displayMetrics.heightPixels * .75
    }

    companion object {
        @Volatile var instance: Guard? = null
        private val connection = MutableStateFlow(false)
        val connectionState = connection.asStateFlow()
        val connected get() = instance != null
    }
}
