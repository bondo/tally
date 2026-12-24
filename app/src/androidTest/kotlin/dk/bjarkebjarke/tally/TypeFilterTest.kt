package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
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

// trace: M2-198.2 LIST-07.1 LIST-07.2 LIST-07.3 LIST-07.4

/**
 * M2-198.2 (LIST-07) on the emulator, on the M2-57 harness: filter the Lists screen to collections, restart the
 * activity, and show all. A restart is the activity closed and launched again, so that a new view model reads the
 * stored choice.
 */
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

        // No collection yet: the message, not the first-use text, and Show all brings the list back.
        choose(R.string.lists_type_collection)
        steps.awaitText(R.string.lists_none_collection)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        steps.text(R.string.lists_show_all).performClick()
        steps.awaitName(plain)

        steps.createList(collection, collection = true)
        steps.backToListsFromList()
        choose(R.string.lists_type_collection)
        awaitOnlyTheCollection()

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

    private fun choose(type: Int) {
        steps.await("the sort and filter button") {
            steps.anyNode(hasContentDescription(context.getString(R.string.lists_sort)))
        }
        compose.onNodeWithContentDescription(context.getString(R.string.lists_sort)).performClick()
        compose.onNodeWithText(context.getString(type)).performClick()
    }

    private fun awaitOnlyTheCollection() {
        steps.awaitName(collection)
        steps.await("the plain list to be hidden") { !steps.anyNode(hasText(plain)) }
        steps.awaitText(R.string.lists_type_collection)
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
    }
}
