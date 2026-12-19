package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.util.UUID

/**
 * #1074: when a flow test ends, the harness has finished clearing Firestore's local files. The sign-out a test ends
 * with makes the app delete them in a clear that outlives the test's scope; the next test's start-up then opened a new
 * client on files still being deleted (`SQLITE_READONLY_DBMOVED`, an SDK panic that killed the process). The rule
 * outside the harness looks right after it returns, so a clear still running shows as files left. The second test is
 * the negative case: nothing was signed in.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class FlowHarnessClearTest {
    @get:Rule(order = 0)
    val noFilesLeft = NoFirestoreFilesAfter()

    @get:Rule(order = 1)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) { }
    private val account = AccountSteps(compose, context, steps)

    /** P15: ATF checks run before every action, and on the whole screen below. */
    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
    }

    /** What every flow test ends with: a plain sign-out, nothing waits for the clear it starts. */
    @After
    fun tearDown() {
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun aSignedInTestLeavesNoFirestoreFilesWhenItEnds() {
        account.signUpVerified("harness-${UUID.randomUUID()}@example.com", "correct-horse-battery", "Alma Andersen")
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
    }

    @Test
    fun aTestThatSignsNobodyInLeavesNoFirestoreFilesEither() {
        compose.waitForIdle()
    }

    /** After the rules inside it ended (the body passed): the app's Firestore databases are gone. */
    class NoFirestoreFilesAfter : TestRule {
        override fun apply(
            base: Statement,
            description: Description,
        ): Statement =
            object : Statement() {
                override fun evaluate() {
                    base.evaluate()
                    val context = ApplicationProvider.getApplicationContext<Context>()
                    assertEquals(emptyList<String>(), context.databaseList().filter { it.startsWith("firestore.") })
                }
            }
    }
}
