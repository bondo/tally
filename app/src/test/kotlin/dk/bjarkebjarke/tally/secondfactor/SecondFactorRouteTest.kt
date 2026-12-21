package dk.bjarkebjarke.tally.secondfactor

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import io.kotest.matchers.shouldBe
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

// trace: M2-49.5.4 AUTH-09.3

/** M2-49.5.4 (AUTH-09.3, wireframe 31, class A): the real view model over a fake resolver, on the screen. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SecondFactorRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val connectivity = FakeConnectivity()
    private val resolver = FakeSecondFactorResolver()
    private val calls = mutableListOf<String>()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private lateinit var viewModel: SecondFactorViewModel

    private fun show() {
        viewModel = SecondFactorViewModel(SecondFactor(connectivity, resolver))
        compose.setContent {
            TallyTheme(false) {
                SecondFactorRoute(
                    viewModel,
                    onBack = { calls += "back" },
                    onDone = { calls += "done" },
                    onStartAgain = { calls += "expired" },
                )
            }
        }
    }

    private fun verify(code: String) {
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput(code)
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.waitForIdle()
    }

    @Test
    fun showsTheTitleTheNoteTheCodeFieldAndVerify() {
        show()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertIsDisplayed()
        compose.onNodeWithText("Open your authenticator app and enter the 6-digit code for Tally.").assertIsDisplayed()
        compose.onNodeWithText("Code").assertIsDisplayed()
        compose.onNodeWithText("Verify").assertIsDisplayed()
    }

    @Test
    fun aCorrectCodeCallsDoneOnceAndEmptiesTheField() {
        show()
        verify("482193")
        resolver.codes shouldBe listOf("482193")
        calls shouldBe listOf("done")
        viewModel.uiState.value.code shouldBe ""
    }

    @Test
    fun theFieldTakesOnlyDigitsAndAtMostSix() {
        show()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("12a34 56789")
        viewModel.uiState.value.code shouldBe "123456"
    }

    @Test
    fun aWrongCodeIsAFieldError() {
        resolver.answer = TotpAnswer.WrongCode
        show()
        verify("111111")
        compose.onNodeWithText("That code is not right").assertIsDisplayed()
        compose
            .onNodeWithTag(SECOND_FACTOR_CODE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Error) shouldBe "That code is not right"
        calls shouldBe emptyList()
    }

    @Test
    fun aShortCodeIsAFieldErrorAndAsksNothing() {
        show()
        verify("4821")
        compose.onNodeWithText("That code is not right").assertIsDisplayed()
        resolver.codes shouldBe emptyList()
    }

    @Test
    fun tooManyAttemptsSaysTryAgainLater() {
        resolver.answer = TotpAnswer.TooManyAttempts
        show()
        verify("111111")
        compose.onNodeWithText("Too many attempts, try again later").assertIsDisplayed()
    }

    @Test
    fun offlineSaysItNeedsAConnectionAndAsksNothing() {
        connectivity.online = false
        show()
        verify("111111")
        compose.onNodeWithText("This needs a connection").assertIsDisplayed()
        resolver.codes shouldBe emptyList()
    }

    @Test
    fun whenNothingWaitsForACodeTheHostStartsAgainOnce() {
        resolver.answer = TotpAnswer.NotSignedIn
        show()
        verify("111111")
        calls shouldBe listOf("expired")
    }

    @Test
    fun backEmptiesTheCodeAndGoesBack() {
        show()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("1234")
        compose.onNodeWithContentDescription("Back").performClick()
        calls shouldBe listOf("back")
        viewModel.uiState.value.code shouldBe ""
    }

    // R1-01: system Back leaves the step the same way as the top bar's arrow.
    @Test
    fun systemBackEmptiesTheCodeAndItsErrorAndGoesBack() {
        resolver.answer = TotpAnswer.WrongCode
        show()
        verify("111111")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        calls shouldBe listOf("back")
        viewModel.uiState.value.code shouldBe ""
        viewModel.uiState.value.codeWrong shouldBe false
    }
}
