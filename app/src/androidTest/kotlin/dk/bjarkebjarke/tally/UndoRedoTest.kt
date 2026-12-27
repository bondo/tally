package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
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

// trace: M3-05 ITEM-06.1 ITEM-07.1

/** Undo and Redo of a tick on the open list, over the real data layer, on the M2-57 harness. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class UndoRedoTest {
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
    fun aTickIsTakenBackAndPutOnAgain() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val email = "undo-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, "correct horse battery", "Sam")
        steps.verifyEmail(email)
        steps.saveNameIfAsked("Sam")
        steps.createList("Groceries", collection = false)
        steps.addItem("Milk")
        steps.tickHave("Milk")

        tap(R.string.open_list_undo)
        awaitMessageAndItsEnd(context.getString(R.string.open_list_undone_ticked, "Milk"))
        awaitBox("Milk", on = false)
        awaitEnabled(R.string.open_list_redo)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

        tap(R.string.open_list_redo)
        awaitMessageAndItsEnd(context.getString(R.string.open_list_redone_ticked, "Milk"))
        awaitBox("Milk", on = true)
        steps.backToListsFromList()
        steps.signOutFromAccount()
    }

    /** A tap on an Undo or Redo that is off does nothing, so the button is waited for first. */
    private fun tap(label: Int) {
        awaitEnabled(label)
        compose.onNodeWithContentDescription(context.getString(label)).performClick()
    }

    private fun awaitEnabled(label: Int) {
        val text = context.getString(label)
        steps.await("\"$text\" to be on") { steps.anyNode(hasContentDescription(text) and isEnabled()) }
    }

    /** The box comes back through the Firestore listener, which Compose does not idle for. */
    private fun awaitBox(
        name: String,
        on: Boolean,
    ) {
        val box = hasContentDescription(context.getString(R.string.open_list_have_it, name))
        steps.await("the box of \"$name\" ${if (on) "on" else "off"}") {
            steps.anyNode(box and if (on) isOn() else isOff())
        }
    }

    /** The snackbar's own node fails the touch target check of the next action (M2-51): it has to go first. */
    private fun awaitMessageAndItsEnd(text: String) {
        steps.await("the message \"$text\"") { steps.hasExactText(text) }
        steps.await("the message \"$text\" to go") { !steps.hasExactText(text) }
    }
}
