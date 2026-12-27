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
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

// trace: M3-05 ITEM-06.1 ITEM-07.1
// trace: M3-28 ITEM-06.3
// trace: M3-28.1 ITEM-06.3

/** Undo and Redo on the open list, over the real data layer, on the M2-57 harness. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class UndoRedoTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val list = "Groceries ${UUID.randomUUID().toString().take(8)}" // other tests' lists stay on the server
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
    fun aTickIsTakenBackAndPutOnAgainAndPassedOverOnceAnotherPhoneTookItOff() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val email = "undo-${UUID.randomUUID()}@example.com"
        steps.createAccount(email, "correct horse battery", "Sam")
        steps.verifyEmail(email)
        steps.saveNameIfAsked("Sam")
        steps.createList(list, collection = false)
        steps.addItem("Milk")
        steps.addItem("Eggs")
        steps.tickHave("Milk")

        tap(R.string.open_list_undo)
        awaitMessageAndItsEnd(context.getString(R.string.open_list_undone_ticked, "Milk"))
        awaitBox("Milk", on = false)
        awaitEnabled(R.string.open_list_redo)
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

        tap(R.string.open_list_redo)
        awaitMessageAndItsEnd(context.getString(R.string.open_list_redone_ticked, "Milk"))
        awaitBox("Milk", on = true)

        untickElsewhere("Milk")
        awaitBox("Milk", on = false)
        tap(R.string.open_list_undo) // one tap, past the tick to the add of Eggs
        val skipped = context.resources.getQuantityString(R.plurals.open_list_steps_skipped, 1, 1)
        awaitMessageAndItsEnd(context.getString(R.string.open_list_undone_added, "Eggs") + "\n$skipped")
        steps.await("\"Eggs\" to go") { !steps.hasExactText("Eggs") }
        awaitBox("Milk", on = false)
        steps.backToListsFromList()
        steps.signOutFromAccount()
    }

    /** Another phone takes the tick of [item], the only one, off, as the rules count it. */
    private fun untickElsewhere(item: String) {
        Tasks.await(FirebaseFirestore.getInstance().waitForPendingWrites(), SENT_SECONDS, TimeUnit.SECONDS)
        val path = "lists/${checkNotNull(AdminReads.listId(list))}"
        val id = AdminReads.ids("$path/items").single { AdminReads.field("$path/items/$it", "name") == item }
        EmulatorRest.commitAsAdmin(
            write("$path/items/$id", "have" to json("booleanValue", false), "updatedBy" to json("stringValue", "bob")),
            write(path, "haveCount" to json("integerValue", "0")),
            idempotent = true,
        )
    }

    private fun json(
        type: String,
        value: Any,
    ) = JSONObject().put(type, value)

    private fun write(
        path: String,
        vararg fields: Pair<String, JSONObject>,
    ) = JSONObject()
        .put("update", json("name", EmulatorRest.document(path)).put("fields", JSONObject(fields.toMap())))
        .put("updateMask", json("fieldPaths", JSONArray(fields.map { it.first })))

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

    private companion object {
        const val SENT_SECONDS = 20L
    }
}
