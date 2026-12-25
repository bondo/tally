package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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

// trace: M2-197.5 LIST-05.1

/**
 * LIST-05 on the M2-57 harness: pin the list that is last in both orders, and it is first in both, also after a
 * restart (a new activity, so a new view model reads the stores). The two other lists are in a different order in
 * each, so that each choice of order is seen to take effect.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class PinListTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val suffix = UUID.randomUUID().toString().take(SUFFIX)

    // Created first and last by name: last in both orders.
    private val pinned = "Zebra $suffix"
    private val apples = "Apples $suffix"
    private val mango = "Mango $suffix"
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
    fun aPinnedListComesFirstInBothOrdersAlsoAfterARestart() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val email = "pin-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        listOf(pinned, apples, mango).forEach {
            steps.createList(it, collection = false)
            steps.backToListsFromList()
        }
        awaitOrder(mango, apples, pinned, marked = false)

        steps.openList(pinned)
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        steps.text(R.string.open_list_pin).performClick()
        steps.awaitText(R.string.open_list_pinned)
        // The snackbar's own node fails the touch target check of the next action (M2-51): let it go first.
        steps.await("the pinned message to go") { !steps.has(R.string.open_list_pinned) }
        steps.backToListsFromList()
        // Opened after it, so only the pin keeps the pinned one first under "Last opened".
        listOf(apples, mango).forEach {
            steps.openList(it)
            steps.backToListsFromList()
        }

        awaitOrder(pinned, mango, apples)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        sortBy(R.string.lists_sort_name)
        awaitOrder(pinned, apples, mango)

        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitOrder(pinned, apples, mango)
        sortBy(R.string.lists_sort_last_opened)
        awaitOrder(pinned, mango, apples)
        steps.signOutFromAccount()
    }

    private fun sortBy(order: Int) {
        compose.onNodeWithContentDescription(context.getString(R.string.lists_sort)).performClick()
        steps.text(order).performClick()
    }

    /** Waits for the rows of [names] from the top down, with the pin on the pinned one's row only if [marked]. */
    private fun awaitOrder(
        vararg names: String,
        marked: Boolean = true,
    ) = steps.await("the order ${names.joinToString()}") {
        val tops = names.mapNotNull(::top)
        tops.size == names.size && tops.zipWithNext().all { (above, below) -> above < below } &&
            steps.anyNode(hasText(pinned) and hasContentDescription(pinMark())) == marked
    }

    private fun pinMark() = context.getString(R.string.lists_pinned)

    /** Null while [name] is not on exactly one node, as during a transition. */
    private fun top(name: String) =
        compose
            .onAllNodes(hasText(name))
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.boundsInRoot
            ?.top

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val SUFFIX = 6
    }
}
