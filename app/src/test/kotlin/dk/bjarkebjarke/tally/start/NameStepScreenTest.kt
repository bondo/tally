package dk.bjarkebjarke.tally.start

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.openlist.dispatchImeInset
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-39.2 AUTH-12.2 AUTH-12.3
// trace: M2-372.1.1 SYNC-01.6 SYNC-01.7

/** M1-39.2 (AUTH-12, wireframe 42): the name step in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class NameStepScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val names = mutableListOf<String>()
    private var continued = 0

    private val current = mutableStateOf(NameStepUiState())

    private fun show(state: NameStepUiState = NameStepUiState(name = "Sam Jensen", fromGoogle = true)) {
        current.value = state
        compose.setContent {
            TallyTheme(false) {
                NameStepScreen(current.value, NameStepActions({ names += it }, { continued++ }, {}))
            }
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun englishFromGoogle() {
        show()
        compose.onNodeWithText("What should we call you?").assert(isHeading)
        compose
            .onNodeWithText(
                "We filled this in from your Google account. Your household sees this name, never your email.",
            ).assertExists()
        compose.onNodeWithText("Your name").assertExists()
        compose.onNode(hasSetTextAction()).assertTextContains("Sam Jensen")
        compose.onNodeWithText("Continue").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishFromGoogle() {
        show()
        compose.onNodeWithText("Hvad skal vi kalde dig?").assert(isHeading)
        compose
            .onNodeWithText("Vi har udfyldt det fra din Google-konto. Din husstand ser dette navn, aldrig din e-mail.")
            .assertExists()
        compose.onNodeWithText("Dit navn").assertExists()
        compose.onNodeWithText("Fortsæt").assertHasClickAction()
    }

    /** Not filled in from Google (an email account with no saved name): the note does not claim it was. */
    @Test
    @Config(qualifiers = "en")
    fun englishWithoutAGoogleName() {
        show(NameStepUiState())
        compose.onNodeWithText("Your household sees this name. Your email is never shown.").assertExists()
        compose.onNodeWithText("We filled this in", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishWithoutAGoogleName() {
        show(NameStepUiState())
        compose.onNodeWithText("Din husstand ser dette navn. Din e-mail vises aldrig.").assertExists()
        compose.onNodeWithText("Vi har udfyldt", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun theFieldErrorsInEnglish() {
        show(NameStepUiState(nameError = NameError.Empty))
        compose.onNodeWithText("Enter your name").assertExists()
        show2(NameStepUiState(nameError = NameError.TooLong))
        compose.onNodeWithText("Use at most 50 characters").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun theFieldErrorsInDanish() {
        show(NameStepUiState(nameError = NameError.Empty))
        compose.onNodeWithText("Skriv dit navn").assertExists()
        show2(NameStepUiState(nameError = NameError.TooLong))
        compose.onNodeWithText("Brug højst 50 tegn").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noErrorShowsWhenThereIsNone() {
        show()
        compose.onNodeWithText("Enter your name").assertDoesNotExist()
        compose.onNodeWithText("Use at most 50 characters").assertDoesNotExist()
    }

    /** The step is required: no back arrow, and the only buttons are the field's and Continue. */
    @Test
    @Config(qualifiers = "en")
    fun thereIsNoBackArrow() {
        show()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size shouldBe 2
    }

    @Test
    fun typingContinueAndTheKeyboardsDoneCallTheirCallbacks() {
        show(NameStepUiState())
        compose.onNode(hasSetTextAction()).performTextInput("Sam")
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        compose.onNode(hasSetTextAction()).performImeAction()
        names shouldBe listOf("Sam")
        continued shouldBe 2
    }

    @Test
    fun continueWaitsWhileBusy() {
        show(NameStepUiState(name = "Sam", busy = true))
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).assertIsNotEnabled()
    }

    @Test
    fun continueIsEnabledOtherwise() {
        show()
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).assertIsEnabled()
    }

    private val profiles = FakeProfileRepository()
    private var hidden = 0

    private val keyboard =
        object : SoftwareKeyboardController {
            override fun show() = Unit

            override fun hide() {
                hidden++
            }
        }

    /** The step as the app has it, over a phone that is full. */
    private fun fullPhone() {
        profiles.saving = NameSaving.NoRoom
        val model = NameStepViewModel(FakeAccountProfiles(), profiles, SavedStateHandle())
        model.nameChanged("Sam")
        compose.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                TallyTheme(false) { NameStepRoute(model) }
            }
        }
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
    }

    @Test
    @Config(qualifiers = "en")
    fun onAFullPhoneContinueSaysSoEachTimeAndTheNameStays() {
        val text = "Your phone is out of storage. The change was not saved."
        compose.mainClock.autoAdvance = false
        fullPhone()
        repeat(2) {
            compose.mainClock.advanceTimeBy(SHOWN_MS)
            compose.onNodeWithText(text).assertIsDisplayed()
            compose.onNode(hasSetTextAction()).assertTextContains("Sam")
            compose.mainClock.advanceTimeBy(OVER_MS)
            compose.onNodeWithText(text).assertDoesNotExist()
            compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        }
    }

    /** Self-review: before Android 11 the window does not hear of the keyboard, which would cover the message. */
    @Test
    @Config(qualifiers = "en")
    fun onAFullPhoneTheKeyboardClosesAndQuickTapsSayItOnce() {
        compose.mainClock.autoAdvance = false
        fullPhone()
        repeat(2) {
            compose.mainClock.advanceTimeBy(SHOWN_MS)
            hidden shouldBe it + 1
            compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        }
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.onNodeWithText("Your phone is out of storage. The change was not saved.").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(OVER_MS)
        compose.onNodeWithText("Your phone is out of storage. The change was not saved.").assertDoesNotExist()
    }

    /** R1-02 of #1990: the second refusal comes before the screen has looked at the first. */
    @Test
    @Config(qualifiers = "en")
    fun onAFullPhoneTwoTapsWithinAFrameSaySoAndSoDoesALaterOne() {
        val text = "Your phone is out of storage. The change was not saved."
        compose.mainClock.autoAdvance = false
        fullPhone()
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        repeat(2) {
            compose.mainClock.advanceTimeBy(SHOWN_MS)
            compose.onNodeWithText(text).assertIsDisplayed()
            compose.mainClock.advanceTimeBy(OVER_MS)
            compose.onNodeWithText(text).assertDoesNotExist()
            compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        }
    }

    @Test
    @Config(qualifiers = "da")
    fun theMessageOfAFullPhoneInDanishShowsAboveTheKeyboard() {
        fullPhone()
        val message = compose.onNodeWithText("Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt.")
        val before = message.assertIsDisplayed().getUnclippedBoundsInRoot().bottom
        compose.dispatchImeInset(KEYBOARD_PX)
        before shouldBeGreaterThan message.getUnclippedBoundsInRoot().bottom
    }

    /** The same screen in another state. */
    private fun show2(state: NameStepUiState) {
        current.value = state
        compose.waitForIdle()
    }

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    // trace: M2-314
    @Test
    @Config(qualifiers = "da")
    fun theFieldsErrorForTalkBackIsTheLimit() {
        show(NameStepUiState(nameError = NameError.TooLong))
        compose
            .onNode(
                hasSetTextAction(),
            ).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Brug højst 50 tegn"))
    }

    private companion object {
        const val KEYBOARD_PX = 200
        const val SHOWN_MS = 500L
        const val OVER_MS = 5_000L // a short snackbar stays 4 s
    }
}
