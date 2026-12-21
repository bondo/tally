package dk.bjarkebjarke.tally

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-111

/**
 * M2-111 (#1196, cause a hypothesis): the add sheet moves when the keyboard opens, outside Compose's idling, so a click
 * at the bounds read before the move lands on the scrim and dismisses the sheet. `clickWhenSettled` clicks only once a
 * node's bounds have stopped changing. The node here moves on the main looper, which Compose does not wait for.
 */
@RunWith(AndroidJUnit4::class)
class JourneyStepsSettledClickTest {
    @get:Rule
    val compose = createComposeRule()

    private val steps = JourneySteps(compose, ApplicationProvider.getApplicationContext<Context>()) { }
    private var offsetDp by mutableIntStateOf(0)
    private var clicks = 0
    private var clickedAtOffset = -1

    /** P15: ATF checks run before every action. */
    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    private fun show() =
        compose.setContent {
            Box(
                Modifier
                    .offset(y = offsetDp.dp)
                    .size(48.dp)
                    .testTag(TAG)
                    .semantics { contentDescription = "Settle target" }
                    .clickable {
                        clicks++
                        clickedAtOffset = offsetDp
                    },
            )
        }

    private fun moveEvery(
        periodMs: Long,
        steps: Int,
        stepDp: Int,
    ) {
        val handler = Handler(Looper.getMainLooper())
        for (i in 1..steps) handler.postDelayed({ offsetDp = i * stepDp }, i * periodMs)
    }

    @Test
    fun theClickWaitsUntilTheNodeHasStoppedMoving() {
        show()
        moveEvery(periodMs = 100, steps = 8, stepDp = 20)
        steps.clickWhenSettled(compose.onNodeWithTag(TAG))
        assertEquals(1, clicks)
        assertEquals("clicked after the last move", 8 * 20, clickedAtOffset)
        // Assertions run no accessibility check; only actions do, so run them on the whole screen.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    @Test
    fun aNodeThatNeverSettlesIsNotClickedAndTheWaitFails() {
        show()
        moveEvery(periodMs = 50, steps = 200, stepDp = 1)
        val failure =
            runCatching {
                steps.clickWhenSettled(
                    compose.onNodeWithTag(TAG),
                    timeoutMs = 1_500L,
                )
            }.exceptionOrNull()
        assertTrue("a moving node is not clicked", failure is AssertionError)
        assertEquals(0, clicks)
    }

    private companion object {
        const val TAG = "settle_target"
    }
}
