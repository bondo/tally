package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * M2-57.1 (found by M2-57, R1-01): the second item added to one list hung on the add sheet's Done on the ui job, with
 * no snackbar. The smallest case that shows it: two adds to one list, with and without a tick between. A hang prints
 * the semantics tree ([JourneySteps.addItem]), which says app bug or step defect.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class AddTwoItemsTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val email = "two-${UUID.randomUUID()}@example.com"
    private val suffix = UUID.randomUUID().toString().take(SUFFIX)
    private val first = "First $suffix"
    private val second = "Second $suffix"

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
        Intents.init()
    }

    @After
    fun tearDown() {
        Intents.release()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun twoItemsAddedToOneListBothShow() {
        signUpAndOpenList()
        steps.addItem(first)
        steps.addItem(second)
        assertBoth()
    }

    @Test
    fun twoItemsAddedToOneListWithATickBetweenBothShow() {
        signUpAndOpenList()
        steps.addItem(first)
        steps.tickHave(first)
        steps.addItem(second)
        assertBoth()
        steps.haveBox(first).assertIsOn()
        checkScreen()
    }

    private fun checkScreen() = compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

    private fun assertBoth() {
        assertTrue("$first is missing", steps.hasExactText(first))
        assertTrue("$second is missing", steps.hasExactText(second))
    }

    private fun signUpAndOpenList() {
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        steps.createList("List $suffix", collection = false)
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
    }
}
