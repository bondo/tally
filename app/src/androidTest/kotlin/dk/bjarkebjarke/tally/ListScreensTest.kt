package dk.bjarkebjarke.tally

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * M2-57 (owner decision 7576375018 item 1, F12): the list screens beyond the journey on the emulator, one user:
 * rename (LIST-03), remove with Undo (ITEM-03), the offline banner (SYNC-01) and delete (LIST-04). Each negative case
 * is in its step: an empty name keeps the old one, a dismissed snackbar leaves the item gone, Cancel keeps the list.
 * Stop sharing (VIS-04) has its own test with two users, StopSharingTest. The server's side is read as an
 * administrator ([AdminReads]).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class ListScreensTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) {}
    private val email = "lists-${UUID.randomUUID()}@example.com"
    private val suffix = UUID.randomUUID().toString().take(SUFFIX)
    private val vinyl = "Vinyl $suffix"
    private val doomed = "Gone $suffix"
    private val renamed = "Jazz $suffix"

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        compose.enableAccessibilityChecks()
        Intents.init()
    }

    @After
    fun tearDown() {
        network(on = true)
        Intents.release()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun aCreatorRenamesRemovesWithUndoGoesOfflineAndDeletes() {
        steps.createAccount(email, PASSWORD, NAME)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(NAME)
        steps.createList(vinyl, collection = true)
        steps.addItem(KIND, YEAR)
        // One add per list: a second add on one list hangs on the add sheet's Done on the ui job (R1-01, M2-57.1).
        val id = steps.awaitListId(vinyl)
        theNameIsKeptWhenEmpty(id)
        theBannerShowsOfflineAndATickStillShows(id)
        theRemovedItemComesBackWithUndo(id)
        theRemovedItemIsGoneWhenTheSnackbarGoes(id)
        steps.backToListsFromList()
        steps.createList(doomed, collection = false)
        steps.addItem(SECOND)
        deleteKeepsBothOnCancel(steps.awaitListId(doomed))
        steps.signOutFromAccount()
    }

    /** LIST-03: an empty name is refused and the old name stays, also after Cancel; a new name reaches the server. */
    private fun theNameIsKeptWhenEmpty(id: String) {
        menu(R.string.open_list_rename)
        steps.awaitText(R.string.rename_list_confirm)
        compose.onNode(hasText(vinyl) and hasSetText()).performTextClearance()
        steps.text(R.string.rename_list_confirm).performClick()
        steps.awaitText(R.string.new_list_name_empty)
        steps.text(R.string.new_list_cancel).performClick()
        awaitNo(hasText(context.getString(R.string.rename_list_confirm)))
        assertEquals(vinyl, AdminReads.field("lists/$id", "name"))
        compose.onNodeWithText(vinyl).assertExists()

        menu(R.string.open_list_rename)
        steps.awaitText(R.string.rename_list_confirm)
        compose.onNode(hasText(vinyl) and hasSetText()).performTextClearance()
        steps.type(R.string.new_list_name, renamed)
        steps.text(R.string.rename_list_confirm).performClick()
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { AdminReads.field("lists/$id", "name") == renamed }
        steps.awaitName(renamed)
    }

    /** ITEM-03: Remove shows the snackbar; Undo brings the item back with its year and I have it. */
    private fun theRemovedItemComesBackWithUndo(id: String) {
        removeItem(KIND)
        awaitServerItems(id, emptySet())
        steps.text(R.string.open_list_undo).performClick()
        steps.awaitName(KIND)
        awaitServerItems(id, setOf(KIND))
        val item = itemPath(id, KIND)
        assertEquals(KIND, AdminReads.field(item, "name"))
        assertEquals("true", AdminReads.field(item, "have"))
        assertEquals(YEAR.toString(), AdminReads.field(item, "releaseYear"))
        compose.onNodeWithText(YEAR.toString()).assertExists()
        steps.haveBox(KIND).assertIsOn()
    }

    /** ITEM-03 negative: with the snackbar dismissed, the item is gone on the server. */
    private fun theRemovedItemIsGoneWhenTheSnackbarGoes(id: String) {
        removeItem(KIND)
        compose.onNodeWithContentDescription(snackbarDismiss()).performClick()
        awaitNo(hasText(context.getString(R.string.open_list_undo)))
        awaitServerItems(id, emptySet())
        awaitNo(hasText(KIND))
    }

    /** SYNC-01: offline shows the banner and a tick at once; online again the banner goes and the tick is sent. */
    private fun theBannerShowsOfflineAndATickStillShows(id: String) {
        // The server is read only while the device has its network: the path first, the values after it is back.
        awaitServerItems(id, setOf(KIND))
        val item = itemPath(id, KIND)
        network(on = false)
        steps.awaitText(R.string.offline_banner)
        compose.onAllNodes(hasTestTag(OFFLINE_BANNER_TAG)).fetchSemanticsNodes().also { assertEquals(1, it.size) }
        steps.haveBox(KIND).assertIsOff().performClick()
        compose.waitUntil(TICK_MS) {
            compose
                .onAllNodes(hasContentDescription(context.getString(R.string.open_list_have_it, KIND)) and isOn())
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        steps.haveBox(KIND).assertIsOn()

        network(on = true)
        awaitNo(hasTestTag(OFFLINE_BANNER_TAG))
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { AdminReads.field(item, "have") == "true" }
    }

    /** LIST-04: the confirm names the list and its item count; Cancel keeps both, Delete removes both. */
    private fun deleteKeepsBothOnCancel(id: String) {
        // The fresh add is a queued write: it is on the server before Cancel's check means anything (R3-01).
        awaitServerItems(id, setOf(SECOND))
        menu(R.string.open_list_delete)
        steps.awaitText(R.string.delete_list_title)
        compose
            .onNodeWithText(context.resources.getQuantityString(R.plurals.delete_list_body, 1, doomed, 1))
            .assertExists()
        checkScreen()
        steps.text(R.string.delete_list_cancel).performClick()
        awaitNo(hasText(context.getString(R.string.delete_list_title)))
        assertNotEquals("true", AdminReads.field("lists/$id", "deleting"))
        assertEquals(1, AdminReads.ids("lists/$id/items").size)

        menu(R.string.open_list_delete)
        steps.awaitText(R.string.delete_list_title)
        steps.text(R.string.delete_list_confirm).performClick()
        steps.awaitTag(HOME_TAG)
        awaitNo(hasText(doomed))
        compose.waitUntil(JourneySteps.TIMEOUT_MS) {
            AdminReads.get("lists/$id").length() == 0 && AdminReads.ids("lists/$id/items").isEmpty()
        }
    }

    /** The server's item names of the list, once they are [names] (a write is sent after its local commit). */
    private fun awaitServerItems(
        list: String,
        names: Set<String>,
    ) = compose.waitUntil(JourneySteps.TIMEOUT_MS) {
        AdminReads.ids("lists/$list/items").map { AdminReads.field("lists/$list/items/$it", "name") }.toSet() == names
    }

    private fun itemPath(
        list: String,
        name: String,
    ): String {
        val items = "lists/$list/items"
        val item = AdminReads.ids(items).first { AdminReads.field("$items/$it", "name") == name }
        return "lists/$list/items/$item"
    }

    /** A row's edit sheet, Remove; the snackbar with its Undo shows. */
    private fun removeItem(name: String) {
        compose.onNodeWithText(name).performClick()
        steps.awaitText(R.string.item_sheet_remove)
        // The sheet opens with the cursor in the name, so the keyboard moves it, and on this screen Remove can end up
        // below the visible part: wait for the sheet, scroll to Remove as a user does, and tap it when it is still.
        steps.awaitSettled(steps.text(R.string.item_sheet_edit_title))
        val remove = steps.text(R.string.item_sheet_remove)
        remove.performScrollTo()
        steps.awaitSettled(remove)
        remove.assertIsDisplayed().performClick()
        steps.awaitText(R.string.open_list_undo)
    }

    private fun menu(entry: Int) {
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        compose.onNodeWithText(context.getString(entry)).performClick()
    }

    private fun hasSetText() = hasSetTextAction()

    private fun awaitNo(matcher: SemanticsMatcher) =
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }

    private fun checkScreen() = compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

    /** Material's own label of the snackbar's dismiss action. */
    private fun snackbarDismiss(): String {
        val id = context.resources.getIdentifier("m3c_snackbar_dismiss", "string", context.packageName)
        assertNotEquals("the snackbar dismiss label is not in the app's resources", 0, id)
        return context.getString(id)
    }

    /** The device's network on or off, by the shell as the owner's device test does (M2-57). */
    private fun network(on: Boolean) {
        val word = if (on) "enable" else "disable"
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        listOf("wifi", "data").forEach { automation.executeShellCommand("svc $it $word").close() }
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME = "Alma Andersen"
        const val KIND = "Kind of Blue"
        const val SECOND = "Blue Train"
        const val YEAR = 1959
        const val SUFFIX = 6
        const val TICK_MS = 3_000L
    }
}
