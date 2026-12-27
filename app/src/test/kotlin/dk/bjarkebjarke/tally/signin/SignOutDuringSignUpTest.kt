package dk.bjarkebjarke.tally.signin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-99.1 AUTH-05.6 AUTH-10.1

/** The first call of [sendEmailVerification] waits for [release]: the sign-up's last network step still in flight. */
private class HeldFirstEmail(
    private val fake: FakePasswordAuthentication,
) : PasswordAuthentication by fake {
    val release = CompletableDeferred<Unit>()
    private var calls = 0

    override suspend fun sendEmailVerification(): PasswordAnswer {
        if (calls++ == 0) release.await()
        return fake.sendEmailVerification()
    }
}

/**
 * #1031, R1-01 (round 2): the smoke test's steps through the real create-account screen. Sign out while the first
 * sign-up's last step is in flight, then fill in and tap Create account for the same email; the screen must end on
 * Check your email for the email typed second, whichever answers first.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SignOutDuringSignUpTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // Another password than the account's, so the sign-in after "email in use" is refused.
    private val fake =
        FakePasswordAuthentication(
            createUserAnswer = PasswordAnswer.EmailInUse,
            signInAnswer = PasswordAnswer.Refused,
        )
    private val held = HeldFirstEmail(fake)
    private val savedState = SavedStateHandle()
    private val model =
        CreateAccountViewModel(
            PasswordAccount(FakeConnectivity(), held, NothingToClear) { 0L },
            FakeProfileRepository(mutableListOf()),
            FakeSessionState(),
            savedState,
        )

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun type(
        label: Int,
        text: String,
    ) = compose
        .onNode(hasText(compose.activity.getString(label)) and hasSetTextAction())
        .performTextInput(text)

    private fun fillAndCreate() {
        type(R.string.create_account_name, "Smoke Tester")
        type(R.string.auth_email, "kim@example.com")
        type(R.string.auth_password, "twelve chars!")
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
    }

    private fun signOut() = compose.runOnIdle { model.checkYourEmailShown() }

    @Test
    fun aSecondSignUpTappedWhileTheFirstIsStillRunningEndsOnCheckYourEmail() {
        fake.createUserAnswer = PasswordAnswer.Done
        compose.setContent { TallyTheme(false) { CreateAccountRoute(model, onBack = {}) } }
        fillAndCreate()
        signOut()
        fake.createUserAnswer = PasswordAnswer.EmailInUse
        fillAndCreate()
        compose.runOnIdle { held.release.complete(Unit) }
        compose.waitForIdle()
        model.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
        fake.emails shouldBe List(3) { "kim@example.com" } // the second sign-up also tries to sign in
    }

    @Test
    fun aSecondSignUpTypedAfterTheFirstAnsweredLateSubmitsOnlyWhatWasTypedSecond() {
        fake.createUserAnswer = PasswordAnswer.Done
        compose.setContent { TallyTheme(false) { CreateAccountRoute(model, onBack = {}) } }
        fillAndCreate()
        signOut()
        compose.runOnIdle { held.release.complete(Unit) }
        compose.waitForIdle()
        fake.createUserAnswer = PasswordAnswer.EmailInUse
        fillAndCreate()
        model.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
        fake.emails shouldBe List(3) { "kim@example.com" } // the second sign-up also tries to sign in
    }

    @Test
    fun signOutEmptiesTheFormAndTheSavedNameAndEmailOfTheSignedOutUserWhileTheirSignUpRuns() {
        fake.createUserAnswer = PasswordAnswer.Done
        compose.setContent { TallyTheme(false) { CreateAccountRoute(model, onBack = {}) } }
        fillAndCreate()
        signOut()
        compose.runOnIdle { held.release.complete(Unit) }
        compose.waitForIdle()
        model.uiState.value shouldBe CreateAccountUiState()
        // A process death now: a new view model on the same handle starts empty (R2-02).
        CreateAccountViewModel(
            PasswordAccount(FakeConnectivity(), held, NothingToClear) { 0L },
            FakeProfileRepository(mutableListOf()),
            FakeSessionState(),
            savedState,
        ).uiState.value shouldBe CreateAccountUiState()
    }
}
