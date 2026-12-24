package dk.bjarkebjarke.tally.totp

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
import io.kotest.matchers.nulls.shouldBeNull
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

// trace: M2-49.5.2 AUTH-09.1 AUTH-09.2 AUTH-09.5
// trace: M2-168 AUTH-09.2 AUTH-09.7 AUTH-09.9 AUTH-09.10

/** M2-49.5.2 (AUTH-09.1, AUTH-09.2, AUTH-09.5, wireframes 29, 30): the real view model over [FakeTotpMultiFactor]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TotpEnrolRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val factor = FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "ann@example.com"))
    private val calls = mutableListOf<String>()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show(hasPassword: Boolean = true) {
        val viewModel =
            TotpEnrolViewModel(
                factor,
                TotpKeyNote(),
                FakeSessionState(),
            ) { AccountProfile("Ann", "ann@example.com", hasPassword) }
        compose.setContent {
            TallyTheme(false) {
                TotpEnrolRoute(
                    viewModel,
                    onBack = { calls += "back" },
                    onDone = { calls += "done" },
                    onSignInAgain = {},
                    onStartAgain = { calls += "startAgain" },
                )
            }
        }
    }

    private fun toSetup() {
        show()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
    }

    private fun typeCodeAndTurnOn(code: String) {
        compose.onNodeWithTag(TOTP_CODE_TAG).performTextInput(code)
        compose.onNodeWithTag(TOTP_TURN_ON_TAG).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun theWarningAsksNothingUntilContinue() {
        show()
        compose.onNodeWithTag(TOTP_WARNING_TAG).assertIsDisplayed()
        factor.steps shouldBe emptyList()
    }

    @Test
    fun cancelGoesBackAndAsksNothing() {
        show()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        calls shouldBe listOf("back")
        factor.steps shouldBe emptyList()
    }

    @Test
    fun theSetupStepShowsTheQrCodeAndTheKeyInGroups() {
        toSetup()
        compose.onNodeWithTag(TOTP_SETUP_TITLE_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("QR code for your authenticator app").assertIsDisplayed()
        compose.onNodeWithText("JBSW Y3DP EHPK 3PXP").performScrollTo().assertIsDisplayed()
        factor.steps shouldBe listOf("startEnrollment")
    }

    @Test
    fun aCorrectCodeTurnsTheFactorOnAndCallsDoneOnce() {
        toSetup()
        typeCodeAndTurnOn("482193")
        factor.enrolled shouldBe true
        factor.codes shouldBe listOf("482193")
        calls shouldBe listOf("done")
    }

    @Test
    fun aWrongCodeIsAFieldErrorAndTheFactorStaysOff() {
        factor.finishAnswer = TotpAnswer.WrongCode
        toSetup()
        typeCodeAndTurnOn("111111")
        compose.onNodeWithText("That code is not right").assertIsDisplayed()
        compose
            .onNodeWithTag(TOTP_CODE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Error) shouldBe
            "That code is not right"
        factor.enrolled shouldBe false
        calls shouldBe emptyList()
    }

    @Test
    fun aFiveDigitCodeIsAFieldErrorAndAsksNothing() {
        toSetup()
        typeCodeAndTurnOn("48219")
        compose.onNodeWithText("That code is not right").assertIsDisplayed()
        factor.steps shouldBe listOf("startEnrollment")
    }

    @Test
    fun aRefusedEnrollmentShowsItsLineOnTheWarning() {
        factor.startAnswer = TotpAnswer.EnrollmentRefused
        show()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TOTP_WARNING_TAG).assertIsDisplayed()
        compose.onNodeWithText("Two-step verification cannot be turned on for this account").assertIsDisplayed()
        calls shouldBe emptyList()
    }

    @Test
    fun noOneSignedInStartsAgain() {
        factor.startAnswer = TotpAnswer.NotSignedIn
        show()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        calls shouldBe listOf("startAgain")
    }

    @Test
    fun aGoogleAccountDrawsNothingAndGoesBack() {
        show(hasPassword = false)
        compose.waitForIdle()
        compose.onNodeWithText("Continue").assertDoesNotExist()
        calls shouldBe listOf("back")
        factor.steps shouldBe emptyList()
    }

    private fun application() = RuntimeEnvironment.getApplication()

    private fun openApp() {
        compose.onNodeWithTag(TOTP_OPEN_APP_TAG).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun theLinkIsOpenedOnlyOnTheTap() {
        toSetup()
        shadowOf(application()).nextStartedActivity.shouldBeNull()
        openApp()
        val started = shadowOf(application()).nextStartedActivity
        started.action shouldBe Intent.ACTION_VIEW
        started.dataString shouldBe
            TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "ann@example.com").otpauthUri()
        compose.onNodeWithText(application().getString(R.string.totp_no_app)).assertDoesNotExist()
    }

    @Test
    fun whenNoAppAnswersAMessagePointsToCopyKey() {
        shadowOf(application()).checkActivities(true)
        toSetup()
        openApp()
        compose.onNodeWithText(application().getString(R.string.totp_no_app)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TOTP_COPY_KEY_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun copyKeyPutsTheKeyOnTheClipboardAsSensitive() {
        toSetup()
        compose.onNodeWithTag(TOTP_COPY_KEY_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        val clip = application().getSystemService(ClipboardManager::class.java).primaryClip!!
        clip.getItemAt(0).text.toString() shouldBe "JBSWY3DPEHPK3PXP"
        clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) shouldBe true
    }

    @Test
    fun beforeFinishingTheSetupStepSaysWhatLosingThePhoneCosts() {
        toSetup()
        compose.onNodeWithText(application().getString(R.string.totp_lose_phone)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(application().getString(R.string.totp_started_over)).assertDoesNotExist()
    }

    @Test
    fun aSecondKeyShowsThatSetupStartedOver() {
        val viewModel =
            TotpEnrolViewModel(
                factor,
                TotpKeyNote(),
                FakeSessionState(),
            ) { AccountProfile("Ann", "ann@example.com", true) }
        viewModel.continueFromWarning()
        viewModel.closed()
        compose.setContent { TallyTheme(false) { TotpEnrolRoute(viewModel, {}, {}, {}, {}) } }
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(application().getString(R.string.totp_started_over)).assertIsDisplayed()
    }

    /** AUTH-09.2, AUTH-09.10: the order on screen; what losing the phone costs comes before the field and its Done. */
    @Test
    fun theSetupStepIsInTheOrderOfTheSamePhoneFirst() {
        RuntimeEnvironment.setQualifiers("+w360dp-h1600dp-xhdpi")
        toSetup()
        val tops =
            listOf(
                compose.onNodeWithTag(TOTP_OPEN_APP_TAG),
                compose.onNodeWithTag(TOTP_COPY_KEY_TAG),
                compose.onNodeWithContentDescription("QR code for your authenticator app"),
                compose.onNodeWithText("JBSW Y3DP EHPK 3PXP"),
                compose.onNodeWithText(application().getString(R.string.totp_lose_phone)),
                compose.onNodeWithTag(TOTP_CODE_TAG),
                compose.onNodeWithTag(TOTP_TURN_ON_TAG),
            ).map { it.fetchSemanticsNode().boundsInRoot.top }
        tops shouldBe tops.sorted()
    }

    /** R2-02: at 200 % font on a small phone the warning text does not fit; it scrolls to be reached. */
    @Test
    fun theWarningTextScrollsAtTwiceTheFontSizeOnASmallPhone() {
        RuntimeEnvironment.setQualifiers("+da-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        show()
        compose
            .onNodeWithText(
                RuntimeEnvironment.getApplication().getString(R.string.totp_warning_text),
            ).performScrollTo()
            .assertIsDisplayed()
    }
}
