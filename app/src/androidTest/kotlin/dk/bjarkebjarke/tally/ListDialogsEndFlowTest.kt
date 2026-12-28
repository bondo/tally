package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.openlist.DELETE_LIST_DIALOG_TAG
import dk.bjarkebjarke.tally.openlist.RENAME_LIST_DIALOG_TAG
import dk.bjarkebjarke.tally.openlist.SHARE_LIST_DIALOG_TAG
import dk.bjarkebjarke.tally.openlist.SORT_ORDER_DIALOG_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-180.4

/**
 * M2-180.4 (ADR 0005) on the emulator: a dialog of the open list ends with the list. Each of Rename, Delete, Share and
 * Sort order is open when the list goes away on the server (an administrator removes its document, as a delete on
 * another phone ends it here); the list then comes back and is opened again, and the dialog must not be there.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class ListDialogsEndFlowTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val email = "dialogs-${UUID.randomUUID()}@example.com"
    private val list = "Shelf ${UUID.randomUUID().toString().take(SUFFIX)}"

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun aDialogOpenWhenItsListGoesAwayIsNotThereWhenTheListIsOpenedAgain() {
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        // Share is offered only to a member of a household.
        steps.createHousehold(HOUSEHOLD)
        steps.backToLists()
        steps.createList(list, collection = false)
        val id = steps.awaitListId(list)
        listOf(
            R.string.open_list_rename to RENAME_LIST_DIALOG_TAG,
            R.string.open_list_delete to DELETE_LIST_DIALOG_TAG,
            R.string.open_list_share to SHARE_LIST_DIALOG_TAG,
            R.string.sort_order to SORT_ORDER_DIALOG_TAG,
        ).forEach { (entry, dialog) -> theDialogEndsWithItsList(id, entry, dialog) }
    }

    /** From the open list: the dialog of the menu [entry], the list away and back, and the list open without it. */
    private fun theDialogEndsWithItsList(
        id: String,
        entry: Int,
        dialog: String,
    ) {
        val path = "lists/$id"
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        compose.onNodeWithText(context.getString(entry)).performClick()
        steps.awaitTag(dialog)
        // Assertions run no accessibility check; only actions do, so run them on the screen with the dialog.
        compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        val fields = AdminReads.get(path).getJSONObject("fields")

        EmulatorRest.commitAsAdmin(JSONObject().put("delete", EmulatorRest.document(path)), idempotent = true)
        steps.awaitTag(HOME_TAG)
        // The snackbar's own node fails the touch target check of the next action: let it come and go first.
        steps.awaitText(R.string.open_list_gone)
        steps.await("the list-gone snackbar to go") { !steps.has(R.string.open_list_gone) }

        val document = JSONObject().put("name", EmulatorRest.document(path)).put("fields", fields)
        EmulatorRest.commitAsAdmin(JSONObject().put("update", document), idempotent = true)
        steps.openList(list)
        compose.waitForIdle()
        assertFalse("$dialog came back with its list", steps.hasTag(dialog))
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val HOUSEHOLD = "Andersen Home"
        const val SUFFIX = 6
    }
}
