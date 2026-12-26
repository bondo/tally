package dk.bjarkebjarke.tally

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * trace: M2-365 HH-03.8
 *
 * HH-03 on the emulator: a link as another app sends it. The shell, a different app to Android, starts the VIEW intent
 * with no component and no flag of Tally's own choosing (`am start` adds only NEW_TASK), so the manifest alone decides
 * whether the Tally that is open takes it. The package is named because an emulator has not verified the App Link and
 * would give the link to the browser.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class InviteLinkTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context, ::sendFromAnotherApp)

    private val emailA = "link-a-${UUID.randomUUID()}@example.com"
    private val emailB = "link-b-${UUID.randomUUID()}@example.com"

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
        Intents.init()
    }

    @After
    fun tearDown() {
        Intents.release()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun threeLinksFromAnotherAppLeaveOneTallyAndTheJoinScreenShows() {
        signUpAndVerify(emailA, NAME_A)
        steps.createHousehold(HOUSEHOLD)
        val link = steps.inviteSomeone()
        steps.backToLists()
        steps.signOutFromAccount()
        signUpAndVerify(emailB, NAME_B)

        repeat(LINKS) { steps.openInviteLink(link) }

        steps.awaitText(R.string.join_confirm)
        val live = Stage.values().filter { it != Stage.DESTROYED }.toTypedArray()
        assertEquals("Each link reaches the Tally that is open", 1, mainActivities(*live))
        compose.onNodeWithText(HOUSEHOLD).assertExists()
        // Assertions run no accessibility check; only actions do, so run them on the whole screen.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    private fun sendFromAnotherApp(intent: Intent) {
        // Home first: the person is in the other app when they tap the link.
        shell("input keyevent KEYCODE_HOME")
        awaitHome()
        val started =
            shell(
                "am start -W -a ${intent.action} -c ${Intent.CATEGORY_BROWSABLE} -d ${intent.dataString} " +
                    "-p ${context.packageName}",
            )
        assertTrue("am start: $started", started.contains("Status: ok"))
        compose.waitForIdle()
    }

    /** The key event returns before the system has gone Home: a link sent sooner could be covered by Home. */
    private fun awaitHome() {
        val deadline = SystemClock.uptimeMillis() + JourneySteps.TIMEOUT_MS
        while (mainActivities(Stage.RESUMED, Stage.STARTED, Stage.PAUSED) > 0) {
            check(SystemClock.uptimeMillis() < deadline) { "Tally is still on screen after Home" }
            SystemClock.sleep(POLL_MS)
        }
    }

    /** What the command printed; reading to the end means it has finished. */
    private fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
    }

    private fun mainActivities(vararg stages: Stage): Int {
        var count = 0
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            count =
                stages
                    .flatMap { monitor.getActivitiesInStage(it) }
                    .count { it is MainActivity }
        }
        return count
    }

    private fun signUpAndVerify(
        email: String,
        name: String,
    ) {
        steps.createAccount(email, PASSWORD, name)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(name)
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME_A = "Alma Andersen"
        const val NAME_B = "Bo Berg"
        const val HOUSEHOLD = "Andersen Home"
        const val LINKS = 3
        const val POLL_MS = 50L
    }
}
