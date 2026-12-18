package dk.bjarkebjarke.tally

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.household.CONFIRM_MANAGE_BUTTON_TAG
import dk.bjarkebjarke.tally.household.CREATE_HOUSEHOLD_BUTTON_TAG
import dk.bjarkebjarke.tally.household.DELETE_HOUSEHOLD_BUTTON_TAG
import dk.bjarkebjarke.tally.household.INVITE_BUTTON_TAG
import dk.bjarkebjarke.tally.household.LEAVE_HOUSEHOLD_BUTTON_TAG
import dk.bjarkebjarke.tally.household.MEMBER_MENU_TAG_PREFIX
import dk.bjarkebjarke.tally.signin.EMAIL_FIELD_TAG
import dk.bjarkebjarke.tally.signin.PASSWORD_FIELD_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * M2-56 (owner decision 7576375018 item 1, F12): the household management screens on the emulator, with two users one
 * after the other as in M2-51 (F1): Remove member and its confirm (HH-04), the removed notice (HH-06, wireframe 21),
 * Leave (HH-05, wireframe 34), Make owner, Delete household (wireframe 37) and the household-deleted notice
 * (wireframe 20). Cancel on each confirm changes nothing on the server; a plain member sees no remove or make owner
 * action. Only the screens and notices: the lists that go with a leave, remove or delete are M2-22 and M2-23.
 *
 * One device, so the household-name copy goes with each sign-out and both notices show their text without the name.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class HouseholdManagementTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context, ::viewLink)

    private val emailA = "household-a-${UUID.randomUUID()}@example.com"
    private val emailB = "household-b-${UUID.randomUUID()}@example.com"
    private var householdId = ""
    private val uidB by lazy { uidOf(emailB) }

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
    fun theOwnerRemovesLeavesTransfersAndDeletesAndEachNoticeShows() {
        aMakesTheHouseholdAndBJoins()
        aMemberSeesOnlyLeave()
        theOwnerRemovesB()
        bSeesTheRemovedNotice()
        val third = bJoinsAgainAndLeaves()
        ownershipMovesToB(third)
        bDeletesTheHousehold()
        aSeesTheDeletedNotice()
    }

    private fun aMakesTheHouseholdAndBJoins() {
        // A makes the household and invites B; B joins.
        steps.createAccount(emailA, PASSWORD, NAME_A)
        steps.verifyEmail(emailA)
        steps.saveNameIfAsked(NAME_A)
        steps.createHousehold(HOUSEHOLD)
        val first = invite()
        householdId = first.substringAfterLast('/').substringBefore('_')
        steps.backToLists()
        steps.signOutFromAccount()
        steps.createAccount(emailB, PASSWORD, NAME_B)
        steps.verifyEmail(emailB)
        steps.saveNameIfAsked(NAME_B)
        join(first)
    }

    private fun aMemberSeesOnlyLeave() {
        // A plain member sees neither the owner's actions nor a delete button, only Leave.
        steps.openHousehold()
        steps.awaitText(R.string.household_role_owner)
        assertNoOwnerActions()
        steps.awaitTag(LEAVE_HOUSEHOLD_BUTTON_TAG)
        compose.onAllNodes(hasTestTag(DELETE_HOUSEHOLD_BUTTON_TAG)).assertCountEquals(0)
        steps.backToLists()
        steps.signOutFromAccount()
    }

    private fun theOwnerRemovesB() {
        // HH-04: Cancel on Remove leaves both member docs; Remove takes B out.
        signIn(emailA)
        steps.openHousehold()
        steps.awaitText(R.string.household_role_owner)
        ask(uidB, R.string.household_menu_remove)
        checkScreen()
        steps.text(R.string.household_cancel).performClick()
        awaitNo(hasText(context.getString(R.string.household_cancel)))
        assertEquals(mapOf(uidOf(emailA) to OWNER, uidB to MEMBER), roles())
        compose.onNodeWithText(NAME_B).assertExists()
        ask(uidB, R.string.household_menu_remove)
        confirm()
        awaitNo(hasText(NAME_B))
        assertEquals(setOf(uidOf(emailA)), roles().keys)
        steps.backToLists()
        steps.signOutFromAccount()
    }

    private fun bSeesTheRemovedNotice() {
        // HH-06: B's next start shows the removed notice (wireframe 21); then B can create or join again.
        signIn(emailB)
        steps.awaitText(R.string.gate_notice_removed)
        checkScreen()
        steps.text(R.string.gate_notice_ok).performClick()
        steps.awaitTag(HOME_TAG)
        steps.openHousehold()
        steps.awaitTag(CREATE_HOUSEHOLD_BUTTON_TAG)
        steps.backToLists()
        steps.signOutFromAccount()
    }

    private fun bJoinsAgainAndLeaves(): String {
        // B joins again with a new invite and leaves (HH-05, wireframe 34): Cancel changes nothing.
        signIn(emailA)
        steps.openHousehold()
        val second = invite()
        steps.backToLists()
        steps.signOutFromAccount()
        signIn(emailB)
        join(second)
        steps.openHousehold()
        steps.awaitTag(LEAVE_HOUSEHOLD_BUTTON_TAG)
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).performClick()
        steps.awaitText(R.string.household_leave_title)
        checkScreen()
        steps.text(R.string.household_cancel).performClick()
        awaitNo(hasText(context.getString(R.string.household_leave_title)))
        assertEquals(setOf(uidOf(emailA), uidB), roles().keys)
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).performClick()
        confirm()
        steps.awaitTag(CREATE_HOUSEHOLD_BUTTON_TAG)
        steps.backToLists()
        steps.signOutFromAccount()
        signIn(emailA)
        steps.openHousehold()
        steps.awaitText(R.string.household_role_owner)
        compose.onAllNodes(hasText(NAME_B)).assertCountEquals(0)
        assertEquals(setOf(uidOf(emailA)), roles().keys)
        val third = invite()
        steps.backToLists()
        steps.signOutFromAccount()
        return third
    }

    private fun ownershipMovesToB(third: String) {
        // Transfer (HH-04, wireframe 36): Cancel changes nothing, Make owner swaps the roles.
        signIn(emailB)
        join(third)
        steps.signOutFromAccount()
        signIn(emailA)
        steps.openHousehold()
        steps.awaitText(R.string.household_role_owner)
        ask(uidB, R.string.household_menu_make_owner)
        checkScreen()
        steps.text(R.string.household_cancel).performClick()
        awaitNo(hasTestTag(CONFIRM_MANAGE_BUTTON_TAG))
        assertEquals(mapOf(uidOf(emailA) to OWNER, uidB to MEMBER), roles())
        ask(uidB, R.string.household_menu_make_owner)
        confirm()
        // A is now a member: "(you)" beside Member, no menu on B, no Delete.
        awaitNo(hasTestTag(MEMBER_MENU_TAG_PREFIX + uidB))
        assertEquals(mapOf(uidOf(emailA) to MEMBER, uidB to OWNER), roles())
        assertYouAre(NAME_A, R.string.household_role_member)
        compose.onAllNodes(hasTestTag(DELETE_HOUSEHOLD_BUTTON_TAG)).assertCountEquals(0)
        steps.backToLists()
        steps.signOutFromAccount()
    }

    private fun bDeletesTheHousehold() {
        // B's screen shows B as owner and A as member; Delete (wireframe 37): Cancel changes nothing.
        signIn(emailB)
        steps.openHousehold()
        steps.awaitTag(DELETE_HOUSEHOLD_BUTTON_TAG)
        assertYouAre(NAME_B, R.string.household_role_owner)
        compose
            .onNode(hasText(NAME_A) and hasAnySibling(hasText(context.getString(R.string.household_role_member))))
            .assertExists()
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).performClick()
        steps.awaitText(R.string.household_delete_title)
        checkScreen()
        steps.text(R.string.household_cancel).performClick()
        awaitNo(hasTestTag(CONFIRM_MANAGE_BUTTON_TAG))
        assertEquals(setOf(uidOf(emailA), uidB), roles().keys)
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).performClick()
        confirm()
        steps.awaitTag(CREATE_HOUSEHOLD_BUTTON_TAG)
        steps.backToLists()
        steps.signOutFromAccount()
    }

    private fun aSeesTheDeletedNotice() {
        // HH-06: A's next start shows the household-deleted notice (wireframe 20), without the name: the copy went with
        // A's sign-out on this one device.
        signIn(emailA)
        steps.awaitText(R.string.gate_notice_deleted)
        compose.onNodeWithText(context.getString(R.string.notice_deleted_body)).assertExists()
        checkScreen()
        steps.text(R.string.gate_notice_ok).performClick()
        steps.awaitTag(HOME_TAG)
        steps.signOutFromAccount()
    }

    private fun assertYouAre(
        name: String,
        role: Int,
    ) = compose
        .onNode(
            hasText(context.getString(R.string.household_member_you, name)) and
                hasAnySibling(hasText(context.getString(role))),
        ).assertExists()

    private fun awaitNo(matcher: SemanticsMatcher) =
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }

    /**
     * Invite someone once the button is enabled; a share that never starts fails with the screen's tree, since the
     * ui job's report shows no more than the stack.
     */
    private fun invite(): String {
        // The household screen with its member list, not only a button of a screen still loading.
        steps.awaitText(R.string.household_role_owner)
        steps.awaitTag(INVITE_BUTTON_TAG)
        compose.waitUntil(JourneySteps.TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag(INVITE_BUTTON_TAG) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        val before = serverInvites().size
        try {
            return steps.inviteSomeone()
        } catch (first: ComposeTimeoutException) {
            // Works around #1051; remove with its fix. Its signature: the app says the invite failed and the server
            // holds one more invite. Any other first-try failure (a denial, no user) fails the test.
            val signature = has(R.string.household_invite_failed) && serverInvites().size == before + 1
            if (!signature) throw noShare(first, "at the first try")
            try {
                return steps.inviteSomeone()
            } catch (second: ComposeTimeoutException) {
                throw noShare(second, "after one retry")
            }
        }
    }

    private fun has(res: Int) = compose.onAllNodes(hasText(context.getString(res))).fetchSemanticsNodes().isNotEmpty()

    private fun noShare(
        cause: ComposeTimeoutException,
        note: String = "",
    ): AssertionError {
        val intents = Intents.getIntents().joinToString { "${it.action} ${it.component?.shortClassName}" }
        return AssertionError(
            "No invite was shared $note. ${inviteFacts()}\nIntents: [$intents]. ${whereTheAppIs()}.\n" +
                "Firestore log:\n${firestoreLog()}",
            cause,
        )
    }

    /** The app's own Firestore warnings (a denied write names its path and status there), newest last. */
    private fun firestoreLog(): String =
        try {
            val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "300", "Firestore:W", "*:S"))
            process.inputStream
                .bufferedReader()
                .use { it.readText() }
                .takeLast(LOG_CHARS)
        } catch (e: java.io.IOException) {
            "no log: $e"
        }

    /** Which window has the focus, the activity's state and the signed-in user, for a failure message. */
    private fun whereTheAppIs(): String {
        val focused =
            InstrumentationRegistry
                .getInstrumentation()
                .uiAutomation
                .rootInActiveWindow
                ?.packageName
        val state = compose.activityRule.scenario.state
        return "Focused window: $focused, activity: $state, user: ${FirebaseAuth.getInstance().currentUser?.uid}"
    }

    /** B taps an invite link and confirms the join; the Lists screen follows. */
    private fun join(link: String) {
        steps.openInviteLink(link)
        steps.awaitText(R.string.join_confirm)
        steps.text(R.string.join_confirm).performClick()
        steps.awaitTag(HOME_TAG)
    }

    /** Sign-in through the email screens (AUTH-01) for a user that already exists; Lists or a notice follows. */
    private fun signIn(email: String) {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.onNodeWithTag(SIGN_IN_EMAIL_BUTTON_TAG).performClick()
        steps.awaitTag(SIGN_IN_BUTTON_TAG)
        compose.onNodeWithTag(EMAIL_FIELD_TAG).performTextInput(email)
        compose.onNodeWithTag(PASSWORD_FIELD_TAG).performTextInput(PASSWORD)
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).performClick()
        compose.waitUntil(JourneySteps.TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag(HOME_TAG)).fetchSemanticsNodes().isNotEmpty() ||
                compose
                    .onAllNodes(
                        hasText(context.getString(R.string.gate_notice_ok)),
                    ).fetchSemanticsNodes()
                    .isNotEmpty()
        }
    }

    /** The member's menu, then its entry [item]: the confirm dialog follows. */
    private fun ask(
        uid: String,
        item: Int,
    ) {
        compose.onNodeWithTag(MEMBER_MENU_TAG_PREFIX + uid).performClick()
        compose.onNodeWithText(context.getString(item)).performClick()
        steps.awaitTag(CONFIRM_MANAGE_BUTTON_TAG)
    }

    private fun confirm() {
        compose.onNodeWithTag(CONFIRM_MANAGE_BUTTON_TAG).performClick()
        awaitNo(hasTestTag(CONFIRM_MANAGE_BUTTON_TAG))
    }

    /** A plain member has no menu on any member row. */
    private fun assertNoOwnerActions() {
        compose
            .onAllNodes(hasTestTag(MEMBER_MENU_TAG_PREFIX + uidOf(emailA)))
            .assertCountEquals(0)
        compose
            .onAllNodes(hasTestTag(MEMBER_MENU_TAG_PREFIX + uidOf(emailB)))
            .assertCountEquals(0)
    }

    private fun uidOf(email: String): String = AuthEmulator.accounts(email).getJSONObject(0).getString("localId")

    /** The server's member docs of the household as uid to role, read as an administrator. */
    private fun roles(): Map<String, String> {
        val documents = adminGet("households/$householdId/members").optJSONArray("documents") ?: return emptyMap()
        return (0 until documents.length()).associate {
            val document = documents.getJSONObject(it)
            document.getString("name").substringAfterLast('/') to
                document.getJSONObject("fields").getJSONObject("role").getString("stringValue")
        }
    }

    /** The REST read of [path] as an administrator; an empty object for a path with no document. */
    private fun adminGet(path: String): JSONObject {
        val url =
            URL("http://${EmulatorRest.HOST}:${EmulatorRest.FIRESTORE_PORT}/v1/" + EmulatorRest.document(path))
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.setRequestProperty("Authorization", "Bearer owner")
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_FOUND) return JSONObject()
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    /** The codes of the household's invites on the server, read as an administrator. */
    private fun serverInvites(): List<String> {
        val documents = adminGet("invites?pageSize=1000").optJSONArray("documents") ?: return emptyList()
        return (0 until documents.length())
            .map { documents.getJSONObject(it).getString("name").substringAfterLast('/') }
            .filter { it.startsWith("${householdId}_") }
    }

    /**
     * The first line of the failure of [invite]: the button's state, the error texts on screen and the server's
     * invites and cap count for the household, each of which decides a different fix.
     */
    private fun inviteFacts(): String {
        val button = hasTestTag(INVITE_BUTTON_TAG)
        val clickable = compose.onAllNodes(button and isEnabled()).fetchSemanticsNodes().size
        val errors =
            listOf(
                R.string.household_invite_failed,
                R.string.household_invite_limit_unknown,
                R.string.needs_connection,
                R.string.household_manage_failed,
                R.string.household_already,
            ).filter { compose.onAllNodes(hasText(context.getString(it))).fetchSemanticsNodes().isNotEmpty() }
                .map { context.resources.getResourceEntryName(it) }
        val invites = serverInvites()
        val household = adminGet("households/$householdId").optJSONObject("fields")
        val window = household?.optJSONObject("invitesInWindow")?.optString("integerValue")
        return "Invite buttons usable: $clickable, errors on screen: $errors, " +
            "invites on the server: ${invites.size}, " +
            "invitesInWindow: $window, household fields: ${household?.keys()?.asSequence()?.toList()}."
    }

    /** Assertions run no accessibility check; only actions do, so run them on the whole screen. */
    private fun checkScreen() = compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NAME_A = "Alma Andersen"
        const val NAME_B = "Bo Berg"
        const val HOUSEHOLD = "Andersen Home"
        const val OWNER = "owner"
        const val MEMBER = "member"
        const val LOG_CHARS = 3_000
    }
}
