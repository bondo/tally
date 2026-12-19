package dk.bjarkebjarke.tally

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * M2-57 (owner decision 7576375018 item 1, F12), VIS-04: the creator of a shared list stops sharing it; the member's
 * Lists screen no longer shows it after their next sign-in. Negative: the member is offered no Stop sharing (nor
 * Share) in the list's menu. Two users one after the other, as in M2-51 (F1).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class StopSharingTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context, ::viewLink)
    private val emailA = "stop-a-${UUID.randomUUID()}@example.com"
    private val emailB = "stop-b-${UUID.randomUUID()}@example.com"
    private var uidA = ""
    private val list = "Shelf ${UUID.randomUUID().toString().take(SUFFIX)}"

    private fun viewLink(intent: Intent) {
        compose.activityRule.scenario.onActivity {
            it.startActivity(intent.setClass(it, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    /** P15: ATF checks run before every action. */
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
    fun theMemberNoLongerSeesAListItsCreatorStoppedSharing() {
        // A: account, household, an invite, then signs out; B joins, signs out.
        steps.createAccount(emailA, PASSWORD, NAME_A)
        steps.verifyEmail(emailA)
        steps.saveNameIfAsked(NAME_A)
        uidA = FirebaseAuth.getInstance().currentUser!!.uid
        steps.createHousehold(HOUSEHOLD)
        val link = steps.inviteSomeone()
        steps.backToLists()
        steps.signOutFromAccount()
        steps.createAccount(emailB, PASSWORD, NAME_B)
        steps.verifyEmail(emailB)
        steps.saveNameIfAsked(NAME_B)
        steps.openInviteLink(link)
        steps.awaitText(R.string.join_confirm)
        steps.text(R.string.join_confirm).performClick()
        steps.awaitTag(HOME_TAG)
        steps.signOutFromAccount()

        // A shares a list.
        steps.signIn(emailA, PASSWORD)
        steps.createList(list, collection = false)
        steps.addItem(ITEM)
        steps.shareList()
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { AdminReads.listId(list) != null }
        val id = checkNotNull(AdminReads.listId(list))
        // The household id comes from A's own user document, not from the list.
        val household = checkNotNull(AdminReads.field("users/$uidA", "householdId"))
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { AdminReads.field("lists/$id", "sharedWith") == household }
        steps.backToListsFromList()
        steps.signOutFromAccount()

        // B sees it and is offered neither Share nor Stop sharing.
        steps.signIn(emailB, PASSWORD)
        steps.awaitName(list)
        steps.openList(list)
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        steps.awaitText(R.string.open_list_delete)
        assertNone(R.string.open_list_stop_sharing)
        assertNone(R.string.open_list_share)
        compose.onNodeWithText(context.getString(R.string.open_list_rename)).assertExists()
        steps.text(R.string.open_list_rename).performClick()
        steps.text(R.string.new_list_cancel).performClick()
        steps.backToListsFromList()
        steps.signOutFromAccount()

        // A stops sharing: the list is private to A again, with its item.
        steps.signIn(emailA, PASSWORD)
        steps.openList(list)
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        compose.onNodeWithText(context.getString(R.string.open_list_stop_sharing)).performClick()
        steps.awaitText(R.string.stop_sharing_confirm)
        checkScreen()
        steps.text(R.string.stop_sharing_confirm).performClick()
        awaitNo(hasText(context.getString(R.string.stop_sharing_title)))
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { AdminReads.field("lists/$id", "sharedWith") == "null" }
        assertEquals(1, AdminReads.ids("lists/$id/items").size)
        steps.backToListsFromList()
        steps.awaitName(list)
        steps.signOutFromAccount()

        // B's next sign-in: the list is gone from B's Lists screen.
        steps.signIn(emailB, PASSWORD)
        // B owns no list, so the loaded empty state shows before the absence means anything (Loading shows HOME too).
        steps.awaitText(R.string.lists_empty_title)
        awaitNo(hasText(list))
        steps.signOutFromAccount()
    }

    /** Assertions run no accessibility check; only actions do, so run them on the whole screen. */
    private fun checkScreen() = compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

    private fun assertNone(res: Int) =
        assertEquals(0, compose.onAllNodes(hasText(context.getString(res))).fetchSemanticsNodes().size)

    private fun awaitNo(matcher: SemanticsMatcher) =
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME_A = "Alma Andersen"
        const val NAME_B = "Bo Berg"
        const val HOUSEHOLD = "Andersen Home"
        const val ITEM = "Oat milk"
        const val SUFFIX = 6
    }
}
