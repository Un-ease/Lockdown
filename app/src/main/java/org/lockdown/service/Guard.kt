package org.lockdown.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.*
import android.view.accessibility.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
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
    private var screen = ""
    private var current = ""
    private var lastPeeks: Set<String>? = null
    private val observations = Channel<Set<String>>(Channel.UNLIMITED)
    private val scan = Runnable { inspect() }
    fun refresh() {
        handler.removeCallbacks(scan)
        handler.post(scan)
    }

    override fun onServiceConnected() {
        subscribed = -1
        instance = this
        coordinator.scope.launch {
            for (packages in observations) coordinator.reconcile(visiblePeeks = packages)
        }
        coordinator.sync()
    }

    override fun onDestroy() {
        instance = null
        observations.close()
        handler.removeCallbacksAndMessages(null)
        coordinator.sync()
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
        }
        refresh()
    }

    private fun inspect() {
        val f = coordinator.frame.value ?: return
        val events = if (!f.on) {
            0
        } else {
            val content = if (f.options.domains.values.any { it.isNotEmpty() }) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED or content
        }
        if (subscribed != events) {
            val info = serviceInfo ?: return
            info.eventTypes = events
            serviceInfo = info
            subscribed = events
        }
        val peeking = mutableSetOf<String>()
        if (f.on && getSystemService(PowerManager::class.java).isInteractive) inspectWindows(f, peeking)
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
                    handler.postDelayed(scan, 1250)
                    return
                }
                last = elapsed
                coordinator.scope.launch { coordinator.store.dao.log(Event("block", System.currentTimeMillis(), pkg)) }
                performGlobalAction(GLOBAL_ACTION_HOME)
                handler.postDelayed({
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
        val connected get() = instance != null
    }
}
