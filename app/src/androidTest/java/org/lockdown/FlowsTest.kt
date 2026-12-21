package org.lockdown

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.lockdown.core.schedule.Level
import org.lockdown.core.schedule.Rule as Window
import org.lockdown.data.Config
import org.lockdown.data.Snapshot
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
        repeat(12) {
            compose.waitForIdle()
            val label = if (compose.onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty()) "Continue" else "Skip for now"
            click(label)
        }
        click("Finish setup")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Focus now").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun switchTabsWithoutWaitingForAFade() {
        reset()
        compose.mainClock.autoAdvance = false
        try {
            for ((tab, content) in listOf("Apps" to "Manage profiles", "Schedules" to "Add schedule", "Home" to "Focus now")) {
                compose.onNodeWithContentDescription(tab).performClick()
                compose.mainClock.advanceTimeBy(96)
                compose.onNodeWithText(content).assertIsDisplayed()
                if (tab != "Home") compose.onNodeWithText("Focus now").assertDoesNotExist()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun addSchedule() {
        reset()
        compose.onNodeWithContentDescription("Schedules").performClick()
        click("Add schedule")
        click("Save")
        compose.waitUntil(10000) { compose.activity.engine.frame.value!!.config.rules.size == 1 }
    }

    @Test fun toggleApp() {
        reset()
        compose.onNodeWithContentDescription("Apps").performClick()
        val enabled = isToggleable() and isEnabled() and isOff()
        compose.waitUntil(10000) { compose.onAllNodes(enabled).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(enabled).onFirst().performClick()
        compose.waitUntil(10000) { compose.activity.engine.frame.value!!.config.profiles.getValue("Default").overrides.containsValue(true) }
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
        click("All morning")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Locked until", substring = true).fetchSemanticsNodes().isNotEmpty() }
        reset()
    }
}
