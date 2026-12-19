package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.signin.EMAIL_FIELD_TAG
import dk.bjarkebjarke.tally.signin.PASSWORD_FIELD_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator

/**
 * M2-55 (owner decision 7576375018 item 1, F12): the steps of the account and start screens on the device, on top of
 * [JourneySteps]. Nodes by string resource and tag, never English literals.
 */
class AccountSteps(
    private val compose: ComposeTestRule,
    private val context: Context,
    val steps: JourneySteps,
) {
    /** A new, verified user with a saved name, on Lists (the journey's first steps). */
    fun signUpVerified(
        email: String,
        password: String,
        name: String,
    ) {
        steps.createAccount(email, password, name)
        steps.verifyEmail(email)
        steps.saveNameIfAsked(name)
    }

    /** Sign-in through the email screens (AUTH-07) up to Lists. */
    fun signIn(
        email: String,
        password: String,
    ) {
        attemptSignIn(email, password)
        steps.awaitTag(HOME_TAG)
    }

    /** The email sign-in form filled and sent; from the start screen, or again on the form (fields replaced). */
    fun attemptSignIn(
        email: String,
        password: String,
    ) {
        if (!steps.hasTag(SIGN_IN_BUTTON_TAG)) {
            steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
            compose.onNodeWithTag(SIGN_IN_EMAIL_BUTTON_TAG).performClick()
            steps.awaitTag(SIGN_IN_BUTTON_TAG)
        }
        replaceTagged(EMAIL_FIELD_TAG, email)
        replaceTagged(PASSWORD_FIELD_TAG, password)
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).performClick()
    }

    private fun replaceTagged(
        tag: String,
        text: String,
    ) {
        compose.onNodeWithTag(tag).performTextClearance()
        compose.onNodeWithTag(tag).performTextInput(text)
    }

    /** The field labelled [label] on the screen (not in a dialog): its text replaced by [text]. */
    fun replaceField(
        label: Int,
        text: String,
    ) {
        val field = compose.onNode(hasText(context.getString(label)) and hasSetTextAction())
        field.performTextClearance()
        field.performTextInput(text)
    }

    /** From the sign-in screen: Email, Forgot password? (wireframe 28). */
    fun openResetPassword() {
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.onNodeWithTag(SIGN_IN_EMAIL_BUTTON_TAG).performClick()
        steps.awaitText(R.string.email_signin_forgot)
        steps.text(R.string.email_signin_forgot).performClick()
        steps.awaitText(R.string.reset_title)
    }

    /** Account from Lists. */
    fun openAccount() {
        compose.onNodeWithContentDescription(context.getString(R.string.account_open)).performClick()
        steps.awaitText(R.string.account_title)
    }

    /** Back from Account to Lists. */
    fun closeAccount() {
        compose.onNodeWithContentDescription(context.getString(R.string.account_back)).performClick()
        steps.awaitTag(HOME_TAG)
    }

    /** Back from Change password to Account. */
    fun closeAccountFromChangePassword() {
        compose.onNodeWithContentDescription(context.getString(R.string.account_back)).performClick()
        steps.awaitText(R.string.account_title)
    }

    /** Account's Sign out (Account is open). */
    fun signOut() {
        steps.text(R.string.account_sign_out).performClick()
        steps.awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
    }

    /** A button of the open dialog: the row behind it can carry the same text (Delete account). */
    fun dialogButton(res: Int): SemanticsNodeInteraction =
        compose.onNode(hasText(context.getString(res)) and hasAnyAncestor(isDialog()))

    /** Whether the open dialog shows [res]. */
    fun dialogHas(res: Int): Boolean =
        compose
            .onAllNodes(hasText(context.getString(res)) and hasAnyAncestor(isDialog()))
            .fetchSemanticsNodes()
            .isNotEmpty()

    /** The dialog field labelled [label] (by its text or description): its text replaced by [text]. */
    fun replaceInDialog(
        label: Int,
        text: String,
    ) {
        val field =
            compose.onNode(
                (hasText(context.getString(label)) or hasContentDescription(context.getString(label))) and
                    hasSetTextAction() and hasAnyAncestor(isDialog()),
            )
        field.performTextClearance()
        field.performTextInput(text)
    }

    fun snackbarGone(res: Int) = compose.waitUntil(JourneySteps.TIMEOUT_MS) { !steps.has(res) }

    fun uidOf(email: String): String = AuthEmulator.accounts(email).getJSONObject(0).getString("localId")

    fun textOnScreen(text: String): Boolean = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    fun awaitTextOnScreen(text: String) = compose.waitUntil(JourneySteps.TIMEOUT_MS) { textOnScreen(text) }
}
