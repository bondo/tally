package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-198.2 LIST-07.1 LIST-07.2 LIST-07.3

/** LIST-07 on the M2-57 harness: filter, restart (a new activity, so a new view model reads the store), show all. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class TypeFilterTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val suffix = UUID.randomUUID().toString().take(SUFFIX)
    private val plain = "Groceries $suffix"
    private val collection = "Vinyl $suffix"
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        scenario?.close()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun theFilterStaysOverARestartAndShowAllTurnsItOff() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val email = "filter-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        steps.createList(plain, collection = false)
        steps.backToListsFromList()

        steps.createList(collection, collection = true)
        steps.backToListsFromList()
        compose.onNodeWithContentDescription(context.getString(R.string.lists_sort)).performClick()
        steps.text(R.string.lists_type_collection).performClick()
        awaitOnlyTheCollection()
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitOnlyTheCollection()

        // The chip is the one node with the type's name; a tap shows all.
        steps.text(R.string.lists_type_collection).performClick()
        steps.awaitName(plain)
        steps.awaitName(collection)
        compose.onNodeWithText(context.getString(R.string.lists_type_collection)).assertDoesNotExist()
        steps.signOutFromAccount()
    }

    private fun awaitOnlyTheCollection() =
        steps.await("only the collection and its chip") {
            steps.hasExactText(collection) && !steps.anyNode(hasText(plain)) &&
                steps.has(R.string.lists_type_collection)
        }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
    }
}
