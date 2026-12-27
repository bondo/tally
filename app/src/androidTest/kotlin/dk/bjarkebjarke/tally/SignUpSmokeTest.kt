package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * M2-50.1 (owner decision 7576210653 item 1, F2, F4, F5): sign-up through the real email screens, against the Auth
 * emulator. Nodes by string resource and tag; every test signs out at the end.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class SignUpSmokeTest {
    @get:Rule(order = 0)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** P15: ATF checks run before every action. */
    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    @After
    fun signOut() = FirebaseAuth.getInstance().signOut()

    @Test
    fun creatingAnAccountShowsCheckYourEmailAndTheEmulatorHoldsTheAccount() {
        val email = freshEmail()
        createAccount(email, PASSWORD)
        awaitText(R.string.verify_title)
        checkScreen()
        compose.waitUntil(TIMEOUT_MS) { AuthEmulator.accounts(email).length() == 1 }
        assertEquals(1, AuthEmulator.accounts(email).length())
    }

    // trace: M2-368 AUTH-05.8

    /** AUTH-05.8: a second sign-up with the same email and password signs in to the account and makes no other. */
    @Test
    fun creatingTheSameAccountAgainSignsInToIt() {
        val email = freshEmail()
        createAccount(email, PASSWORD)
        awaitText(R.string.verify_title)
        // R1-02: the sign-up is finished only when its last network step (the verification email) is done; signing
        // out earlier can leave the second run on Check your email.
        compose.waitUntil(TIMEOUT_MS) { AuthEmulator.oobCodes(email, "VERIFY_EMAIL").isNotEmpty() }
        val uid = checkNotNull(FirebaseAuth.getInstance().currentUser).uid
        compose.onNodeWithText(context.getString(R.string.account_sign_out)).performClick()
        awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)

        createAccount(email, PASSWORD)
        // The wait is the check: an email-in-use field error would keep the form and time out. The screen names the
        // typed email, as a new account's does.
        awaitText(R.string.verify_title)
        compose.onNodeWithText(context.getString(R.string.verify_body, email)).assertExists()
        assertEquals(1, AuthEmulator.accounts(email).length())
        compose.waitUntil(TIMEOUT_MS) { AuthEmulator.oobCodes(email, "VERIFY_EMAIL").size == 2 }
        assertEquals(uid, FirebaseAuth.getInstance().currentUser?.uid)
    }

    @Test
    fun aShortPasswordShowsTheFieldErrorAndMakesNoAccount() {
        val email = freshEmail()
        createAccount(email, ELEVEN_CHARACTERS)
        awaitText(R.string.create_account_password_short)
        checkScreen()
        assertEquals(0, AuthEmulator.accounts(email).length())
    }

    private fun createAccount(
        email: String,
        password: String,
    ) {
        awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.onNodeWithTag(SIGN_IN_EMAIL_BUTTON_TAG).performClick()
        awaitText(R.string.email_signin_create)
        compose.onNodeWithText(context.getString(R.string.email_signin_create)).performClick()
        awaitTag(CREATE_ACCOUNT_BUTTON_TAG)
        type(R.string.create_account_name, "Smoke Tester")
        type(R.string.auth_email, email)
        type(R.string.auth_password, password)
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
    }

    private fun type(
        label: Int,
        text: String,
    ) = compose
        .onNode(hasText(context.getString(label)) and hasSetTextAction())
        .performTextInput(text)

    /** #1031: a timeout names what the screen showed (its texts, field errors and tags), so a flake names its cause. */
    private fun awaitText(res: Int) =
        try {
            compose.waitUntil(TIMEOUT_MS) {
                compose.onAllNodes(hasText(context.getString(res))).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError(
                "No \"${context.getString(res)}\" within $TIMEOUT_MS ms; the screen showed: ${screenSummary()}",
                timeout,
            )
        }

    private fun screenSummary(): String =
        compose
            .onAllNodes(isRoot(), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { it.withDescendants() }
            .flatMap { node ->
                val config = node.config
                listOfNotNull(
                    config.getOrNull(SemanticsProperties.TestTag)?.let { "tag=$it" },
                    config.getOrNull(SemanticsProperties.Text)?.joinToString("|")?.let { "text=$it" },
                    config.getOrNull(SemanticsProperties.Error)?.let { "error=$it" },
                )
            }.joinToString("; ")

    private fun SemanticsNode.withDescendants(): List<SemanticsNode> =
        listOf(this) + children.flatMap { it.withDescendants() }

    private fun awaitTag(tag: String) =
        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodes(hasTestTag(tag))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

    /** Assertions run no accessibility check; only actions do, so run them on the whole screen. */
    private fun checkScreen() =
        reportingAccessibilityFailures {
            compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks()
        }

    private fun freshEmail() = "signup-${UUID.randomUUID()}@example.com"

    private companion object {
        const val TIMEOUT_MS = 15_000L

        // Between Firebase's own minimum (6) and the app's (12): only the app's check refuses it (R1-01).
        const val ELEVEN_CHARACTERS = "abcdefghijk"
        const val PASSWORD = "correct-horse-battery"
    }
}
