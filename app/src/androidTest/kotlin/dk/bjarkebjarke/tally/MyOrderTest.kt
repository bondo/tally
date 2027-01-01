package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.openlist.OPEN_LIST_ITEMS_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-270.8.3 ITEM-08.1 ITEM-08.2 ITEM-08.6
// trace: M3-25 ITEM-08.15
// trace: M3-25.3 ITEM-08.15
// trace: M3-25.4 ITEM-08.15
// trace: M2-270.10.2 ITEM-08.4

/**
 * My order on the open list over the real data layer, on the M2-57 harness: chosen, then an item added, which is last
 * although its name comes first, then moved, with Undo and Redo of that, also after a restart (a new activity, so a new
 * view model reads the list). And a row dragged past the bottom edge of a list of 30 lands last, also after a restart.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class MyOrderTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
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
    fun anItemAddedInMyOrderIsLastAndItsMoveIsTakenBackAndMadeAgainAlsoAfterARestart() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val email = "order-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, "correct horse battery", "Sam")
        steps.verifyEmail(email)
        steps.saveNameIfAsked("Sam")
        steps.createList("Groceries", collection = false)
        steps.addItem("Milk")
        steps.addItem("Bread")
        awaitOrder("Bread", "Milk")

        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        steps.text(R.string.sort_order).performClick()
        steps.awaitText(R.string.sort_order_mine_note)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        steps.text(R.string.sort_order_mine_note).performClick()

        steps.addItem("Apples")
        awaitOrder("Bread", "Milk", "Apples")

        val handle = context.getString(R.string.open_list_move_handle, "Apples")
        compose.onNodeWithContentDescription(handle).performClick()
        steps.text(R.string.open_list_move_top).performClick()
        awaitOrder("Apples", "Bread", "Milk")
        step(R.string.open_list_undo, R.string.open_list_undone_moved)
        awaitOrder("Bread", "Milk", "Apples")
        step(R.string.open_list_redo, R.string.open_list_redone_moved)
        awaitOrder("Apples", "Bread", "Milk")

        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        steps.openList("Groceries")
        awaitOrder("Apples", "Bread", "Milk")
        steps.backToListsFromList()
        steps.signOutFromAccount()
    }

    @Test
    fun aRowDraggedPastTheEdgeOfAListOfThirtyKeepsItsPlaceAfterARestart() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val email = "drag-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, "correct horse battery", "Sam")
        steps.verifyEmail(email)
        steps.saveNameIfAsked("Sam")
        steps.createList("Errands", collection = false)
        val names = (1..30).map { "Errand " + it.toString().padStart(2, '0') }
        // Last name first: each new item is then at the top, where it is on screen
        names.reversed().forEach { steps.addItem(it) }

        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        steps.text(R.string.sort_order).performClick()
        steps.awaitText(R.string.sort_order_mine_note)
        steps.text(R.string.sort_order_mine_note).performClick()
        // The handles come with My order; the rows are already in this order by name
        val handle = context.getString(R.string.open_list_move_handle, names[0])
        scrollTo(0)
        steps.await("the handles") { steps.anyNode(hasContentDescription(handle)) }

        // A finger on the first row's handle, taken to the list's bottom edge and left there while the list scrolls
        // One gesture: each one starts with accessibility checks, which are for a list at rest
        val list = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG)
        val end = list.fetchSemanticsNode().boundsInRoot.bottom
        val node = compose.onNodeWithContentDescription(handle)
        val by =
            end -
                node
                    .fetchSemanticsNode()
                    .boundsInRoot.center.y
        node.performTouchInput {
            down(center)
            repeat(DRAG_STEPS) { moveBy(Offset(0f, by / DRAG_STEPS)) }
            repeat(DRAG_RESTS) { moveBy(Offset.Zero, DRAG_REST_MS) }
            up()
        }
        // Said once the move is queued, so that closing the screen cannot lose it
        val said = context.getString(R.string.open_list_moved, names[0], names.size, names.size)
        steps.await("\"$said\" to be said") { steps.anyNode(hasContentDescription(said, substring = true)) }
        awaitOrder(names.last(), names[0])

        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        steps.openList("Errands")
        awaitOrder(names[1], names[2])
        scrollTo(names.lastIndex)
        awaitOrder(names.last(), names[0])
        steps.backToListsFromList()
        steps.signOutFromAccount()
    }

    private fun scrollTo(index: Int) {
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(index)
    }

    /** Taps [button], Undo or Redo, once it is on, and waits for its [message] of Apples to come and to go (M2-51). */
    private fun step(
        button: Int,
        message: Int,
    ) {
        val label = context.getString(button)
        steps.await("\"$label\" to be on") { steps.anyNode(hasContentDescription(label) and isEnabled()) }
        compose.onNodeWithContentDescription(label).performClick()
        val text = context.getString(message, "Apples")
        steps.await("the message \"$text\"") { steps.hasExactText(text) }
        steps.await("the message \"$text\" to go") { !steps.hasExactText(text) }
    }

    /** Waits for the rows of [names] from the top down. */
    private fun awaitOrder(vararg names: String) =
        steps.await("the order ${names.joinToString()}") {
            val tops =
                names.mapNotNull {
                    compose
                        .onAllNodes(hasText(it))
                        .fetchSemanticsNodes()
                        .singleOrNull()
                        ?.boundsInRoot
                        ?.top
                }
            tops.size == names.size && tops.zipWithNext().all { (above, below) -> above < below }
        }

    private companion object {
        const val DRAG_STEPS = 20

        /** Ten seconds at the edge, more than twice what the list of 30 takes to scroll to its end. */
        const val DRAG_RESTS = 100
        const val DRAG_REST_MS = 100L
    }
}
