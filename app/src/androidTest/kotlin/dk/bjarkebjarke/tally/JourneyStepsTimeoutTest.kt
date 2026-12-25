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
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-107
// trace: M2-228
// trace: M2-260.1.1

/**
 * M2-107 (#1141): a step's wait that times out names the wait and the screen it saw, so a flaky timeout shows what
 * the screen held instead of only that 20 s passed. The negative cases: a wait that is met throws nothing, and a wait
 * on an activity without a hierarchy still reports (no throw from the dump itself).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class JourneyStepsTimeoutTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /** P15: ATF checks run before every action of every test in this class. */
    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    private fun steps() = JourneySteps(compose, ApplicationProvider.getApplicationContext<Context>()) { }

    private fun failureOf(block: () -> Unit): Throwable? = runCatching(block).exceptionOrNull()

    @Test
    fun aTimedOutTagWaitNamesTheTagAndTheVisibleScreen() {
        val steps = steps()
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        val failure = failureOf { steps.awaitTag("no-such-tag", SHORT_WAIT_MS) }
        assertNotNull("the wait must fail", failure)
        val message = failure!!.message.orEmpty()
        assertTrue("names the awaited tag: $message", message.contains("no-such-tag"))
        assertTrue("waited the given time: $message", message.contains("after $SHORT_WAIT_MS ms"))
        assertTrue("shows a tag of the visible screen: $message", message.contains(SIGN_IN_EMAIL_BUTTON_TAG))
    }

    @Test
    fun aMetWaitThrowsNothing() {
        val steps = steps()
        assertNull(failureOf { steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG) })
        // Assertions run no accessibility check; only actions do, so run them on the whole screen.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    @Test
    fun aTimedOutWaitWithoutAHierarchyStillReportsTheWait() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        val failure = failureOf { steps().awaitTag("no-such-tag", SHORT_WAIT_MS) }
        assertNotNull("the wait must fail", failure)
        val message = failure!!.message.orEmpty()
        assertTrue("names the awaited tag: $message", message.contains("no-such-tag"))
        assertTrue("waited the given time: $message", message.contains("after $SHORT_WAIT_MS ms"))
        assertTrue("says there was no screen: $message", message.contains("no Compose hierarchy"))
    }

    /** M2-228: what a timed-out Create household adds; signed out, there is no users doc to read. */
    @Test
    fun theCreateFactsSayTheLogAndThatNobodyIsSignedIn() {
        val steps = steps()
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        val facts = steps.createFacts(System.currentTimeMillis())
        assertTrue(facts, facts.startsWith("create log: "))
        assertTrue(facts, facts.endsWith("nobody is signed in"))
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    /**
     * M2-228: a createHousehold that cannot succeed (a name over the screen's 50, so no create is sent) reports the
     * facts, the signed-in user's among them.
     */
    @Test
    fun aTimedOutCreateHouseholdReportsTheCreateAndTheServer() {
        val steps = steps()
        val email = "timeout-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, "correct-horse-battery", NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        val failure = failureOf { steps.createHousehold("n".repeat(51), SHORT_WAIT_MS) }
        val message = failure?.message.orEmpty()
        assertTrue(message, message.contains("create log: "))
        assertTrue(message, message.contains("server: screen shows no create message; "))
        assertTrue(message, message.contains("email_verified now: true; users doc name set: true, "))
        assertTrue(message, message.contains("householdId set: false"))
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    private companion object {
        const val NAME = "Tina Timeout"

        /** For a wait that must time out: the report is the same, and nothing else is waited for. */
        const val SHORT_WAIT_MS = 2_000L
    }
}
