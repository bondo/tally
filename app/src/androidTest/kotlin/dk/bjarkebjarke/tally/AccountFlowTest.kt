package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.account.CHANGE_PASSWORD_BUTTON_TAG
import dk.bjarkebjarke.tally.account.DELETE_ACCOUNT_PASSWORD_TAG
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import dk.bjarkebjarke.tally.signin.SEND_LINK_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import javax.inject.Inject

/**
 * M2-55 (owner decision 7576375018 item 1, F12): the account screens no other flow test opens, once each on the
 * device against the Auth and Firestore emulators, ATF checks on (P15): reset password (AUTH-08), change password
 * (AUTH-10), edit your name (AUTH-12, wireframe 43) and delete account (AUTH-04, wireframe 18's dialogs). Every test
 * signs out at the end (F4); a deleted account has no session left.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class AccountFlowTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var sessionNotes: SessionNoteStore

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val steps = JourneySteps(compose, context) { }
    private val account = AccountSteps(compose, context, steps)
    private val email = "account-${UUID.randomUUID()}@example.com"

    /** P15: ATF checks run before every action. */
    @Before
    fun setUp() {
        compose.enableAccessibilityChecks()
    }

    @After
    fun tearDown() {
        FirebaseAuth.getInstance().signOut()
    }

    @Test
    fun resetPasswordSendsTheEmailToAnAccountAndTheSameMessageToAnUnknownEmail() {
        account.signUpVerified(email, PASSWORD, NAME)
        account.openAccount()
        account.signOut()

        account.openResetPassword()
        checkScreen()
        sendResetLink(email)
        // The email "sent" is the Auth emulator's PASSWORD_RESET code for this address.
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { AuthEmulator.oobCodes(email, PASSWORD_RESET).isNotEmpty() }

        // Negative: an unknown email shows the same message (AUTH-10) and gets no code.
        val unknown = "nobody-${UUID.randomUUID()}@example.com"
        sendResetLink(unknown)
        assertEquals(emptyList<String>(), AuthEmulator.oobCodes(unknown, PASSWORD_RESET))
    }

    // trace: M2-127.2.1 AUTH-07.2 AUTH-11.1
    @Test
    fun aChangedPasswordSignsInAgainAndTheOldOneNoLonger() {
        account.signUpVerified(email, PASSWORD, NAME)
        account.openAccount()
        steps.text(R.string.account_change_password).performClick()
        steps.awaitTag(CHANGE_PASSWORD_BUTTON_TAG)
        checkScreen()
        steps.type(R.string.change_password_current, PASSWORD)
        steps.type(R.string.change_password_new, NEW_PASSWORD)
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        // Account says so, then the snackbar goes before the next action (M2-51).
        steps.awaitText(R.string.account_password_changed)
        account.snackbarGone(R.string.account_password_changed)

        account.signOut()
        // The old password no longer signs in (the same form, fields replaced), the new one does.
        account.attemptSignIn(email, PASSWORD)
        // The debug build has Google sign-in on, whose wrong-password text adds a hint.
        compose.waitUntil(JourneySteps.TIMEOUT_MS) {
            steps.has(R.string.email_signin_wrong) || steps.has(R.string.email_signin_wrong_google)
        }
        account.signIn(email, NEW_PASSWORD)
    }

    @Test
    fun aWrongCurrentPasswordShowsItsFieldErrorAndTheOldPasswordStillSignsIn() {
        account.signUpVerified(email, PASSWORD, NAME)
        account.openAccount()
        steps.text(R.string.account_change_password).performClick()
        steps.awaitTag(CHANGE_PASSWORD_BUTTON_TAG)
        steps.type(R.string.change_password_current, "not-the-password-1")
        steps.type(R.string.change_password_new, NEW_PASSWORD)
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        steps.awaitText(R.string.change_password_wrong)
        checkScreen()

        account.closeAccountFromChangePassword()
        account.signOut()
        account.signIn(email, PASSWORD)
    }

    @Test
    fun aNewNameShowsInAccountAndOnTheOwnMemberDoc() {
        account.signUpVerified(email, PASSWORD, NAME)
        steps.createHousehold(HOUSEHOLD)
        steps.backToLists()
        account.openAccount()
        steps.text(R.string.account_your_name).performClick()
        steps.awaitText(R.string.edit_name_title)
        checkScreen()

        // Negative first: an empty name shows its error and saves nothing.
        account.replaceInDialog(R.string.create_account_name, "")
        account.dialogButton(R.string.edit_name_save).performClick()
        steps.awaitText(R.string.create_account_name_empty)
        assertEquals(NAME, savedNames().first)

        account.replaceInDialog(R.string.create_account_name, NEW_NAME)
        account.dialogButton(R.string.edit_name_save).performClick()
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { !account.dialogHas(R.string.edit_name_title) }
        account.awaitTextOnScreen(NEW_NAME)
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { savedNames() == Pair(NEW_NAME, NEW_NAME) }
    }

    // trace: M2-191 AUTH-04.4
    @Test
    fun cancelKeepsTheAccountAndDeleteRemovesItAndReturnsToSignIn() {
        account.signUpVerified(email, PASSWORD, NAME)
        val uid = account.uidOf(email)
        account.openAccount()

        // Negative: Cancel keeps the account.
        steps.text(R.string.account_delete).performScrollTo().performClick()
        steps.awaitText(R.string.delete_account_title)
        checkScreen()
        account.dialogButton(R.string.delete_account_cancel).performClick()
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { !steps.has(R.string.delete_account_title) }
        assertTrue(AuthEmulator.accountExists(uid))

        steps.text(R.string.account_delete).performScrollTo().performClick()
        steps.awaitText(R.string.delete_account_title)
        account.dialogButton(R.string.account_delete).performClick()
        // An account with a password asks for it first (wireframe 18).
        steps.awaitTag(DELETE_ACCOUNT_PASSWORD_TAG)
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { account.dialogHas(R.string.delete_account_password_note) }
        account.replaceInDialog(R.string.change_password_current, PASSWORD)
        account.dialogButton(R.string.account_delete).performClick()
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.waitUntil(JourneySteps.TIMEOUT_MS) { !AuthEmulator.accountExists(uid) }
        assertFalse(AuthEmulator.accountExists(uid))
        assertNothingToTell()
    }

    // trace: M2-374 AUTH-02.2

    /** The account is disabled, not deleted, for the reason SessionEmulatorTest gives. */
    @Test
    fun aSessionThatEndsByItselfIsToldOfOnSignInButASignOutIsNot() {
        account.signUpVerified(email, PASSWORD, NAME)
        account.openAccount()
        account.signOut()
        assertNothingToTell()

        account.signIn(email, PASSWORD)
        AuthEmulator.disableUser(account.uidOf(email))
        FirebaseAuth.getInstance().currentUser!!.getIdToken(true) // refused, so Firebase signs out
        steps.awaitText(R.string.signin_session_ended)
        checkScreen()
    }

    /** Waits until no open session is noted: then nothing is, unless an end was noted by mistake. */
    private fun assertNothingToTell() {
        assertNull(runBlocking { sessionNotes.note().first { it != SessionNote.Open } })
    }

    /** The reset screen with [address]: sent, and the same message whether or not an account exists. */
    private fun sendResetLink(address: String) {
        account.replaceField(R.string.auth_email, address)
        compose.onNodeWithTag(SEND_LINK_BUTTON_TAG).performClick()
        steps.awaitText(R.string.reset_sent)
        // Typing clears the sent message, so it is the answer to this address; the call is over with the button back.
        compose.waitUntil(JourneySteps.TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag(SEND_LINK_BUTTON_TAG).assertIsEnabled() }.isSuccess
        }
    }

    /**
     * The users doc's name and the own member doc's displayName, read from the emulator over REST past the rules, so
     * the test is not a second user of the app's Firestore instance (as #1009; #1074, not shown to be its cause).
     */
    private fun savedNames(): Pair<String?, String?> {
        val uid = FirebaseAuth.getInstance().currentUser!!.uid
        val household = EmulatorAdminReads.stringField("users/$uid", "householdId")
        return Pair(
            EmulatorAdminReads.stringField("users/$uid", "name"),
            household?.let { EmulatorAdminReads.stringField("households/$it/members/$uid", "displayName") },
        )
    }

    /** Assertions run no accessibility check; only actions do, so run them on the whole screen. */
    private fun checkScreen() = compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()

    private companion object {
        const val PASSWORD = "correct-horse-battery"
        const val NEW_PASSWORD = "another-horse-staple"
        const val NAME = "Alma Andersen"
        const val NEW_NAME = "Alma Bech"
        const val HOUSEHOLD = "Andersen Home"
        const val PASSWORD_RESET = "PASSWORD_RESET"
    }
}
