package org.lockdown

import android.view.accessibility.AccessibilityEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.lockdown.core.schedule.Level
import org.lockdown.core.schedule.Rule as Window
import org.lockdown.data.Config
import org.lockdown.data.Snapshot
import org.lockdown.service.Guard
import org.lockdown.ui.MainActivity

// Run only on a disposable instrumentation profile.
class FlowsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun reset(ready: Boolean = true) {
        val engine = compose.activity.engine
        runBlocking { engine.reconcile { Snapshot(seeded = true, onboard = ready) } }
        compose.waitForIdle()
    }
    private fun click(label: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(label).onFirst().performScrollTo().performClick()
    }

    @Test fun onboarding() {
        reset(false)
        click("Get started")
        repeat(5) {
            compose.waitForIdle()
            val label = if (compose.onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty()) "Continue" else "Skip for now"
            click(label)
        }
        click("Finish setup")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Focus now").fetchSemanticsNodes().isNotEmpty() }
    }

    // Pages have no background of their own, so even one shared frame shows a ghost of the old page.
    @Test fun tabsNeverShareAFrame() {
        reset()
        val pages = mapOf("Home" to "Focus now", "Schedules" to "Next 7 days", "Apps" to "Manage profiles", "Settings" to "Appearance")
        val engine = compose.activity.engine
        runBlocking { engine.reconcile { it.s.copy(config = Config(listOf(Window("a", "Evening", start = 1200, end = 1260, enabled = false)))) } }
        compose.waitForIdle()
        fun visible() = pages.filterValues { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }.keys
        compose.mainClock.autoAdvance = false
        try {
            for (tab in listOf("Schedules", "Apps", "Settings", "Home", "Apps", "Home")) {
                compose.onNodeWithContentDescription(tab).performClick()
                val frames = List(12) {
                    compose.mainClock.advanceTimeByFrame()
                    visible()
                }
                android.util.Log.i("TabFrames", "$tab $frames")
                check(frames.all { it.size == 1 }) { "$tab: $frames" }
                check(frames.last() == setOf(tab))
            }
        } finally {
            compose.mainClock.autoAdvance = true
            reset()
        }
    }

    // Instrumentation force-stops the service. With -e testGuard true, enable it on
    // the disposable emulator after instrumentation starts, before the first timeout.
    @Test fun repairLostWindowSubscription() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("testGuard") == "true")
        reset()
        val engine = compose.activity.engine
        val expected = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
        fun mask() = Guard.instance?.serviceInfo?.eventTypes
        try {
            runBlocking { engine.focus(1) }
            compose.waitUntil(10000) { mask() == expected }
            compose.runOnIdle {
                val guard = checkNotNull(Guard.instance)
                guard.serviceInfo = guard.serviceInfo.apply { eventTypes = 0 }
                check(mask() == 0)
            }
            compose.waitUntil(8000) { mask() == expected }
        } finally {
            reset()
        }
        compose.waitUntil(5000) { mask() == 0 }
    }

    @Test fun healthReturnsToSettings() {
        reset()
        compose.onNodeWithContentDescription("Settings").performClick()
        click("Health")
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Device Owner setup").assertIsDisplayed()
    }

    @Test fun appSearchSurvivesTabSwitch() {
        reset()
        compose.onNodeWithContentDescription("Apps").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("clock")
        compose.onNodeWithContentDescription("Home").performClick()
        compose.onNodeWithContentDescription("Apps").performClick()
        compose.onNodeWithText("clock").assertExists()
    }

    @Test fun addSchedule() {
        reset()
        compose.onNodeWithContentDescription("Schedules").performClick()
        click("Add schedule")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10000) { compose.activity.engine.frame.value!!.config.rules.size == 1 }
    }

    @Test fun defaultFocusLeavesEverydayAppsAvailable() {
        reset()
        val engine = compose.activity.engine
        try {
            val frame = runBlocking { engine.focus(1) }
            check(frame.decision("com.android.chrome").blocked)
            check(frame.decision("com.instagram.android").blocked)
            check(!frame.decision("com.google.android.calendar").blocked)
            check(!frame.decision("com.google.android.gms").blocked)
            check(!frame.decision("example.newapp").blocked)
        } finally {
            reset()
        }
    }

    @Test fun toggleApp() {
        reset()
        compose.onNodeWithContentDescription("Apps").performClick()
        val enabled = isToggleable() and isEnabled() and isOn()
        compose.waitUntil(10000) { compose.onAllNodes(enabled).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(enabled).onFirst().performClick()
        compose.waitUntil(10000) { compose.activity.engine.frame.value!!.config.profiles.getValue("Default").overrides.containsValue(false) }
    }

    @Test fun lockedFriction() {
        reset()
        val engine = compose.activity.engine
        val rules = listOf(
            Window("a", "All morning", end = 900, level = Level.Locked),
            Window("b", "Evening", start = 899, end = 1, level = Level.Locked)
        )
        runBlocking { engine.reconcile { it.s.copy(config = Config(rules)) } }
        compose.onNodeWithContentDescription("Schedules").performClick()
        compose.onNode(isToggleable() and hasContentDescription("All morning")).performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Locked until", substring = true).fetchSemanticsNodes().isNotEmpty() }
        reset()
    }

    @Test fun editorValidatesAndDeletes() {
        reset()
        val engine = compose.activity.engine
        runBlocking { engine.reconcile { it.s.copy(config = Config(listOf(Window("a", "Evening", start = 1200, end = 1260, enabled = false)))) } }
        compose.onNodeWithContentDescription("Schedules").performClick()
        click("Evening")
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Enter a name.").assertExists()
        click("Delete schedule")
        compose.waitUntil(10000) { engine.frame.value!!.config.rules.isEmpty() }
        reset()
    }

    @Test fun runningSessionReplacesStartControls() {
        reset()
        click("25 min")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Stop session").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Focus now").assertDoesNotExist()
        click("Stop session")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Focus now").fetchSemanticsNodes().isNotEmpty() }
    }
}
