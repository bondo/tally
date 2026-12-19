package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.start.NAME_STEP_CONTINUE_TAG
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * M2-59 (owner decision 7576375018 item 1, F12; AUTH-12): the name step, reached every time. The account is made in
 * the Auth emulator by the app's own Firebase client, so no sign-up screen saves a name; the user then verifies the
 * email and the start asks for the name before Lists.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class NameStepTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) { }
    private var scenario: ActivityScenario<MainActivity>? = null

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
        FirebaseAuth.getInstance().signOut()
    }

    @After
    fun tearDown() {
        scenario?.close()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun anAccountWithNoSavedNameIsAskedForItBeforeLists() {
        val email = "name-step-${UUID.randomUUID()}@example.com"
        val auth = FirebaseAuth.getInstance()
        val user =
            checkNotNull(
                Tasks.await(auth.createUserWithEmailAndPassword(email, PASSWORD), AWAIT_S, TimeUnit.SECONDS).user,
            )
        Tasks.await(user.sendEmailVerification(), AWAIT_S, TimeUnit.SECONDS)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        steps.awaitText(R.string.verify_title)

        steps.verifyEmail(email)
        steps.awaitText(R.string.gate_name_title)
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).assertIsEnabled()
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

        steps.type(R.string.create_account_name, NAME)
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        steps.awaitTag(HOME_TAG)
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Nina"
        const val AWAIT_S = 15L
    }
}
