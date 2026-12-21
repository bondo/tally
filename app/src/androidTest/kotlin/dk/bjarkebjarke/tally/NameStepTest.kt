package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.start.NAME_STEP_CONTINUE_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-59.1 AUTH-12.2

/**
 * M2-59.1 (F12, AUTH-12, wireframe 42): the name step on the device every time. The account is made by the app's own
 * Firebase client, so it has no saved name and the gate must ask; the journey's sign-up saves the name at once and
 * reaches the step only by chance. ATF checks on (P15); the test signs out at the end (F4).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class NameStepTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) { }
    private val email = "namestep-${UUID.randomUUID()}@example.com"

    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun anAccountWithNoSavedNameIsAskedForOneThenContinuesToLists() {
        val auth = FirebaseAuth.getInstance()
        val user = Tasks.await(auth.createUserWithEmailAndPassword(email, PASSWORD)).user!!
        Tasks.await(user.sendEmailVerification())
        steps.awaitText(R.string.verify_title)
        steps.await("the verification email") { AuthEmulator.oobCodes(email, VERIFY_EMAIL).isNotEmpty() }
        steps.verifyEmail(email)

        steps.awaitTag(NAME_STEP_CONTINUE_TAG)
        steps.awaitText(R.string.gate_name_title)
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
        steps.type(R.string.create_account_name, NAME)
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        steps.awaitTag(HOME_TAG)
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Nina Nielsen"
        const val VERIFY_EMAIL = "VERIFY_EMAIL"
    }
}
