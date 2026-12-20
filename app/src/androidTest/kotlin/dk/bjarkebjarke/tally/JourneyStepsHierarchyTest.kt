package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-106

/**
 * M2-106 (#1135): a lookup while the activity has no Compose hierarchy (its window is not attached yet, or already
 * gone: an invite link restarts MainActivity) throws `No compose hierarchies found in the app`. The steps poll inside
 * `waitUntil`, where a throw ends the wait at once, so a poll that finds no hierarchy must count as "not there yet".
 * The test forces the state by destroying the activity, then looks. The second test is the negative case: a live
 * hierarchy still answers.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class JourneyStepsHierarchyTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /** P15: ATF checks run before every action of every test in this class. */
    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    private fun steps() = JourneySteps(compose, ApplicationProvider.getApplicationContext<Context>()) { }

    @Test
    fun aLookupWithoutAHierarchyFindsNothingInsteadOfThrowing() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        val steps = steps()
        assertFalse("no tag on a destroyed activity", steps.hasTag("any-tag"))
        assertFalse("no text on a destroyed activity", steps.has(R.string.app_tag))
        assertFalse("no exact text on a destroyed activity", steps.hasExactText("any-name"))
    }

    @Test
    fun aLookupWithAHierarchyStillAnswers() {
        compose.waitUntil(TIMEOUT_MS) { steps().has(R.string.app_tag) }
        assertFalse("a tag that is not shown is still not found", steps().hasTag("no-such-tag"))
        // Assertions run no accessibility check; only actions do, so run them on the whole screen.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
