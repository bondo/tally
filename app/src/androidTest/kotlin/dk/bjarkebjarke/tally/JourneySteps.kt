package dk.bjarkebjarke.tally

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.household.CREATE_HOUSEHOLD_BUTTON_TAG
import dk.bjarkebjarke.tally.household.INVITE_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator

/**
 * M2-51 (owner decision 7576210653 item 1, F1, F5, F6): the journey's steps, each a named function so a failure names
 * its step; the lists journey (M2-52) reuses them. Nodes by string resource and tag, never English literals.
 */
class JourneySteps(
    private val compose: ComposeTestRule,
    private val context: Context,
    private val openLink: (Intent) -> Unit,
) {
    /** Sign-up through the email screens (AUTH-05) up to Check your email. */
    fun createAccount(
        email: String,
        password: String,
        name: String,
    ) {
        awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.onNodeWithTag(SIGN_IN_EMAIL_BUTTON_TAG).performClick()
        awaitText(R.string.email_signin_create)
        compose.onNodeWithText(context.getString(R.string.email_signin_create)).performClick()
        awaitTag(CREATE_ACCOUNT_BUTTON_TAG)
        type(R.string.create_account_name, name)
        type(R.string.auth_email, email)
        type(R.string.auth_password, password)
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
        awaitText(R.string.verify_title)
        // The sign-up is finished when its last network step, the verification email, is done (R1-02).
        compose.waitUntil(TIMEOUT_MS) { AuthEmulator.oobCodes(email, VERIFY_EMAIL).isNotEmpty() }
    }

    /** The verified button before the link is opened: the user stays on Check your email (#195, Q2 A). */
    fun tapVerifiedBeforeTheLink() {
        compose.onNodeWithText(context.getString(R.string.verify_continue)).performClick()
        awaitText(R.string.verify_not_verified)
        compose.onNodeWithText(context.getString(R.string.verify_title)).assertExists()
        // The snackbar's own node fails the touch target check of the next action (ui job, M2-51): let it go first.
        compose.waitUntil(TIMEOUT_MS) { !has(R.string.verify_not_verified) }
    }

    /** Opens the verification link as a mail app would, then taps the verified button (AUTH-06). */
    fun verifyEmail(email: String) {
        AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, VERIFY_EMAIL).last())
        compose.onNodeWithText(context.getString(R.string.verify_continue)).performClick()
    }

    /**
     * The name step (AUTH-12). Create account saves the typed name, so the gate may already be past it; when the step
     * does show, it is filled and saved. Either way the Lists screen follows.
     */
    fun saveNameIfAsked(name: String) {
        compose.waitUntil(TIMEOUT_MS) { has(R.string.gate_name_title) || hasTag(HOME_TAG) }
        if (has(R.string.gate_name_title)) {
            type(R.string.create_account_name, name)
            compose.onNodeWithText(context.getString(R.string.gate_name_continue)).performClick()
        }
        awaitTag(HOME_TAG)
    }

    /** HH-01: the household screen from Lists, a name, Create household. */
    fun createHousehold(name: String) {
        openHousehold()
        awaitTag(CREATE_HOUSEHOLD_BUTTON_TAG)
        type(R.string.household_name_label, name)
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).performClick()
        awaitTag(INVITE_BUTTON_TAG)
    }

    /**
     * HH-02: Invite someone, with the share sheet stubbed (Espresso-Intents, F6); the link is the one in the shared
     * text. Needs `Intents.init()` before the activity's start of the share.
     */
    fun inviteSomeone(): String {
        Intents.intending(hasAction(Intent.ACTION_CHOOSER)).respondWith(ActivityResult(Activity.RESULT_OK, null))
        // Intents holds every share since Intents.init(): wait for one more than before the click, read the newest.
        val before = shares().size
        compose.onNodeWithTag(INVITE_BUTTON_TAG).performClick()
        compose.waitUntil(TIMEOUT_MS) { shares().size > before }
        return LINK.find(shares().last())!!.value
    }

    /** Back to Lists from the household screen. */
    fun backToLists() {
        compose.onNodeWithContentDescription(context.getString(R.string.account_back)).performClick()
        awaitTag(HOME_TAG)
    }

    /** Account's Sign out, from Lists (AUTH-07). */
    fun signOutFromAccount() {
        compose.onNodeWithContentDescription(context.getString(R.string.account_open)).performClick()
        awaitText(R.string.account_title)
        compose.onNodeWithText(context.getString(R.string.account_sign_out)).performClick()
        awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
    }

    /** A tapped invite link: an `ACTION_VIEW` on MainActivity (PendingInvite). */
    fun openInviteLink(link: String) = openLink(Intent(Intent.ACTION_VIEW, Uri.parse(link)))

    fun openHousehold() {
        compose.onNodeWithContentDescription(context.getString(R.string.home_household)).performClick()
    }

    fun awaitText(res: Int) = compose.waitUntil(TIMEOUT_MS) { has(res) }

    fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { hasTag(tag) }

    fun text(res: Int): SemanticsNodeInteraction = compose.onNodeWithText(context.getString(res))

    private fun has(res: Int) = compose.onAllNodes(hasText(context.getString(res))).fetchSemanticsNodes().isNotEmpty()

    private fun hasTag(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun type(
        label: Int,
        text: String,
    ) = compose.onNode(hasText(context.getString(label)) and hasSetTextAction()).performTextInput(text)

    private fun shares(): List<String> =
        Intents
            .getIntents()
            .filter { it.action == Intent.ACTION_CHOOSER }
            .mapNotNull {
                it
                    .getParcelableExtra(
                        Intent.EXTRA_INTENT,
                        Intent::class.java,
                    )?.getStringExtra(Intent.EXTRA_TEXT)
            }

    companion object {
        const val TIMEOUT_MS = 20_000L
        const val VERIFY_EMAIL = "VERIFY_EMAIL"
        private val LINK = Regex("https://\\S+")
    }
}
