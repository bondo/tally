package dk.bjarkebjarke.tally

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import dk.bjarkebjarke.tally.household.CREATE_HOUSEHOLD_BUTTON_TAG
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * M2-51 (owner decision 7576210653 item 1, F1, F5 to F7, F9): two users one after the other through the real UI,
 * against the Auth and Firestore emulators: sign-up, verification, name, create household (HH-01), invite (HH-02),
 * sign out; the second user's sign-up, the captured link, the join (HH-03) and the member list. Every test signs out
 * at the end (F4).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class JourneyTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context, ::viewLink)

    private fun viewLink(intent: Intent) {
        // Single top: the running MainActivity gets the link in onNewIntent, as a tapped link reaches it.
        compose.activityRule.scenario.onActivity {
            it.startActivity(intent.setClass(it, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
        Intents.init()
    }

    @After
    fun tearDown() {
        Intents.release()
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun theSecondUserJoinsTheFirstUsersHousehold() {
        val link = userACreatesHouseholdAndInvites()

        // A link whose code is changed in one character is not an invite (HH-03): B stays without a household.
        signUpAndVerify(emailB, NAME_B)
        steps.openInviteLink(tampered(link))
        steps.awaitText(R.string.join_unusable)
        steps.text(R.string.join_close).performClick()
        steps.awaitTag(HOME_TAG)
        steps.openHousehold()
        steps.awaitTag(CREATE_HOUSEHOLD_BUTTON_TAG)
        steps.backToLists()

        // The real link joins.
        steps.openInviteLink(link)
        steps.awaitText(R.string.join_confirm)
        compose.onNodeWithText(context.getString(R.string.join_body, HOUSEHOLD)).assertExists()
        checkScreen()
        steps.text(R.string.join_confirm).performClick()
        steps.awaitTag(HOME_TAG)

        steps.openHousehold()
        steps.awaitText(R.string.household_role_owner)
        compose.onNodeWithText(HOUSEHOLD).assertExists()
        // A is the owner; B is a member, named as "(you)".
        compose
            .onNode(hasText(NAME_A) and hasAnySibling(hasText(context.getString(R.string.household_role_owner))))
            .assertExists()
        compose
            .onNode(
                hasText(context.getString(R.string.household_member_you, NAME_B)) and
                    hasAnySibling(hasText(context.getString(R.string.household_role_member))),
            ).assertExists()

        // M2-52, the lists: B signs out; A signs in again and builds the lists (the sign-out clears local data).
        steps.backToLists()
        steps.signOutFromAccount()
        userACreatesAndSharesLists()

        // B sees the shared list, with A's name and its progress, and its item, year and I have it: from the server.
        steps.signIn(emailB, PASSWORD)
        steps.awaitName(COLLECTION)
        compose.onNodeWithText(context.getString(R.string.lists_shared_by, NAME_A)).assertExists()
        compose.onNodeWithText(context.getString(R.string.lists_progress, 1, 1)).assertExists()
        // Private by default (VIS-01): A's plain list is not on B's Lists screen.
        compose.onNodeWithText(PLAIN).assertDoesNotExist()
        steps.openList(COLLECTION)
        steps.awaitName(ITEM_COLLECTION)
        compose.onNodeWithText(RELEASE_YEAR.toString()).assertExists()
        steps.haveBox(ITEM_COLLECTION).assertIsOff()
        steps.backToListsFromList()
        steps.signOutFromAccount()
    }

    /** A's lists: a collection and a plain list, an item each, I have it, the collection shared (LIST-02, ITEM-01). */
    private fun userACreatesAndSharesLists() {
        steps.signIn(emailA, PASSWORD)
        steps.createList(COLLECTION, collection = true)
        steps.addItem(ITEM_COLLECTION, RELEASE_YEAR)
        steps.tickHave(ITEM_COLLECTION)
        steps.shareList()
        steps.backToListsFromList()
        steps.createList(PLAIN, collection = false)
        steps.addItem(ITEM_PLAIN)
        steps.backToListsFromList()
        steps.signOutFromAccount()
    }

    private val emailA = "journey-a-${UUID.randomUUID()}@example.com"

    private val emailB = "journey-b-${UUID.randomUUID()}@example.com"

    /** User A's half: the negative case before the link, the verification, the household and its invite link. */
    private fun userACreatesHouseholdAndInvites(): String {
        steps.createAccount(emailA, PASSWORD, NAME_A)
        checkScreen()
        steps.tapVerifiedBeforeTheLink()
        steps.verifyEmail(emailA)
        steps.saveNameIfAsked(NAME_A)
        steps.createHousehold(HOUSEHOLD)
        val link = steps.inviteSomeone()
        steps.backToLists()
        steps.signOutFromAccount()
        return link
    }

    private fun signUpAndVerify(
        email: String,
        name: String,
    ) {
        steps.createAccount(email, PASSWORD, name)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(name)
    }

    /** Assertions run no accessibility check; only actions do, so run them on the whole screen. */
    private fun checkScreen() = compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

    private fun tampered(link: String): String {
        val last = link.last()
        val changed = if (last == 'A') 'B' else 'A'
        return link.dropLast(1) + changed.also { assertNotEquals(last, it) }
    }

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME_A = "Alma Andersen"
        const val NAME_B = "Bo Berg"
        const val HOUSEHOLD = "Andersen Home"
        const val COLLECTION = "Vinyl"
        const val PLAIN = "Groceries"
        const val ITEM_COLLECTION = "Kind of Blue"
        const val ITEM_PLAIN = "Oat milk"
        const val RELEASE_YEAR = 1959
    }
}
