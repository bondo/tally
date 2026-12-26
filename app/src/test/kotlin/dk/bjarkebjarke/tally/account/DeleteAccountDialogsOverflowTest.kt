package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M2-162 (#787): at Danish 200 % font no Delete account dialog cuts its text off unseen. The failed password prompt
 * shows its last line without scrolling; a dialog that has to scroll marks the side where text is cut.
 *
 * trace: M2-162 LANG-01.2
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeleteAccountDialogsOverflowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = PHONE)
    fun theFailedPasswordPromptShowsItsLastLineWithoutScrolling() {
        show(failed(DeleteAccountStep.Password))
        compose.onNodeWithText(FINISHES).assertFullyShown()
        compose.onNodeWithTag(MORE_BELOW).assertDoesNotExist()
        compose.onNodeWithTag(MORE_ABOVE).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun theFailedConfirmMarksTheCutAndScrollsToItsLastLine() {
        show(failed(DeleteAccountStep.Confirm))
        compose.onNodeWithTag(MORE_BELOW).assertExists()
        compose.onNodeWithTag(MORE_ABOVE).assertDoesNotExist()
        compose.onNodeWithText(FINISHES).performScrollTo().assertFullyShown()
        compose.onNodeWithTag(MORE_ABOVE).assertExists()
        compose.onNodeWithTag(MORE_BELOW).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = SHORT_PHONE)
    fun theTransferDialogScrollsToItsLastLineOnAShortScreen() {
        show(DeleteAccountUiState(step = DeleteAccountStep.TransferFirst))
        compose.onNodeWithTag(MORE_BELOW).assertExists()
        // The one paragraph is taller than what is shown, so scroll by distance: scrolling to the node would not.
        compose
            .onNode(
                hasScrollAction(),
            ).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) shouldBe true }
        compose.onNodeWithTag(MORE_ABOVE).assertExists()
        compose.onNodeWithTag(MORE_BELOW).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = SHORT_PHONE)
    fun theErrorDialogScrollsToItsLastLineOnAShortScreen() {
        show(failed(DeleteAccountStep.None).copy(error = DeleteAccountError.SecondFactorExpired))
        compose.onNodeWithTag(MORE_BELOW).assertExists()
        compose.onNodeWithText(FINISHES).performScrollTo().assertFullyShown()
        compose.onNodeWithTag(MORE_ABOVE).assertExists()
        compose.onNodeWithTag(MORE_BELOW).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun theNoteStaysAwayWhenTypingClearsTheError() {
        var state by mutableStateOf(failed(DeleteAccountStep.Password).copy(hasFailed = true))
        show { state }
        compose.onNodeWithText(NOTE, substring = true).assertDoesNotExist()
        state = state.copy(password = "hunter22", error = null)
        compose.onNodeWithText(NOTE, substring = true).assertDoesNotExist()
    }

    /** After process death the view model starts empty; nothing saved may hide the note of a new flow. */
    @Test
    @Config(qualifiers = PHONE)
    fun aNewFlowAfterProcessDeathShowsTheNoteAgain() {
        var restarted = false
        var asked by mutableStateOf(false)
        val tester = StateRestorationTester(compose)
        tester.setContent {
            val state =
                when {
                    !restarted -> failed(DeleteAccountStep.Password).copy(hasFailed = true)
                    asked -> DeleteAccountUiState(step = DeleteAccountStep.Password)
                    else -> DeleteAccountUiState()
                }
            TallyTheme(false) { DeleteAccountDialogs(state, NoOpDeleteActions) }
        }
        compose.onNodeWithText(NOTE, substring = true).assertDoesNotExist()
        restarted = true
        tester.emulateSavedInstanceStateRestore()
        asked = true
        compose.onNodeWithText(NOTE, substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun theWrongPasswordPromptShowsItsErrorWithoutScrolling() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password, password = "hunter2", passwordWrong = true))
        compose.onNodeWithText(NOTE, substring = true).assertExists()
        compose.onNodeWithText("Forkert adgangskode.", useUnmergedTree = true).assertFullyShown()
        compose.onNodeWithTag(MORE_BELOW).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun theLongestErrorInThePasswordPromptIsReachable() {
        show(failed(DeleteAccountStep.Password).copy(error = DeleteAccountError.SecondFactorExpired))
        compose.onNodeWithText(FINISHES).performScrollTo().assertFullyShown()
        compose.onNodeWithTag(MORE_BELOW).assertDoesNotExist()
    }

    private fun show(state: DeleteAccountUiState) = show { state }

    private fun show(state: () -> DeleteAccountUiState) {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { TallyTheme(false) { DeleteAccountDialogs(state(), NoOpDeleteActions) } }
    }

    private fun failed(step: DeleteAccountStep) =
        DeleteAccountUiState(
            step = step,
            password = "hunter2",
            error = DeleteAccountError.Failed,
            finishesAtNextStart = true,
        )

    /** `assertIsDisplayed` passes for a node cut in half; the bounds in the root are what is left after clipping. */
    private fun SemanticsNodeInteraction.assertFullyShown() {
        val node = fetchSemanticsNode()
        assertEquals("height shown", node.size.height.toFloat(), node.boundsInRoot.height, 0.5f)
    }

    private companion object {
        const val FAR = 10_000f
        const val PHONE = "da-w360dp-h640dp-xhdpi"
        const val SHORT_PHONE = "da-w360dp-h360dp-xhdpi"
        const val FINISHES = "Sletningen bliver færdig, næste gang du åbner Tally."
        const val MORE_ABOVE = DELETE_ACCOUNT_MORE_ABOVE_TAG
        const val MORE_BELOW = DELETE_ACCOUNT_MORE_BELOW_TAG
        const val NOTE = "For at beskytte din konto"
    }
}
