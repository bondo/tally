package dk.bjarkebjarke.tally.processdeath

import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

/**
 * M2-64 (owner decision 7576375018 item 4, F13): the create-account screen keeps what the user typed through rotation
 * and through the death of the app's process (SavedStateHandle), except the password (CreateAccountViewModel, R1-02),
 * and makes no account until Create is tapped.
 */
class CreateAccountSurvivalTest {
    private val app = AppDriver()
    private val email = "survival-${UUID.randomUUID()}@example.com"

    @Before
    fun openCreateAccount() {
        EmulatorRest.requireRunning()
        app.launchFresh()
        app.click(SIGN_IN_EMAIL_BUTTON_TAG)
        app.clickText(CREATE_ACCOUNT_LINK)
        app.type(NAME_TAG, NAME)
        app.type(EMAIL_TAG, email)
        app.type(PASSWORD_TAG, PASSWORD)
    }

    @After
    fun restoreDevice() = app.cleanUp()

    @Test
    fun theNameAndEmailSurviveRotation() {
        app.rotateAndBack()
        assertEquals(NAME, app.textOf(NAME_TAG))
        assertEquals(email, app.textOf(EMAIL_TAG))
    }

    @Test
    fun theNameAndEmailSurviveProcessDeath() {
        val before = app.pid()
        app.killProcess()
        app.returnToTask()
        assertNotEquals("the app must run in a new process", before, app.pid())
        assertEquals(NAME, app.textOf(NAME_TAG))
        assertEquals(email, app.textOf(EMAIL_TAG))
    }

    /** R1-02: the password is typed, it is on the screen before the death, and it is gone after it. */
    @Test
    fun thePasswordDoesNotSurviveProcessDeath() {
        assertEquals(PASSWORD.length, app.textOf(PASSWORD_TAG).length)
        app.killProcess()
        app.returnToTask()
        assertEquals("", app.textOf(PASSWORD_TAG))
    }

    /** Nothing is sent before Create: typing, rotating and dying make no account. */
    @Test
    fun noAccountExistsUntilCreateIsTapped() {
        app.rotateAndBack()
        app.killProcess()
        app.returnToTask()
        app.tag(NAME_TAG) // restored and on the screen before the server is read
        assertEquals(0, AuthEmulator.accounts(email).length())
        app.type(PASSWORD_TAG, PASSWORD)
        app.click(CREATE_ACCOUNT_BUTTON_TAG)
        val deadline = System.currentTimeMillis() + ACCOUNT_MS
        while (AuthEmulator.accounts(email).length() == 0 &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(POLL_MS)
        }
        assertTrue("Create made no account within $ACCOUNT_MS ms", AuthEmulator.accounts(email).length() == 1)
    }

    private companion object {
        // The tags and texts of app/src/main (CreateAccountScreen.kt, SignInScreen.kt; en strings).
        const val SIGN_IN_EMAIL_BUTTON_TAG = "signin_email_button"
        const val CREATE_ACCOUNT_BUTTON_TAG = "create_account_button"
        const val NAME_TAG = "create_account_name_field"
        const val EMAIL_TAG = "create_account_email_field"
        const val PASSWORD_TAG = "create_account_password_field"
        const val CREATE_ACCOUNT_LINK = "Create account"
        const val NAME = "Process Tester"
        const val PASSWORD = "correct-horse-battery"
        const val ACCOUNT_MS = 15_000L
        const val POLL_MS = 250L
    }
}
