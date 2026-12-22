package dk.bjarkebjarke.tally.account

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.TallyTheme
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
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        compose.onNodeWithTag(MORE_ABOVE).assertExists()
        compose.onNodeWithTag(MORE_BELOW).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = SHORT_PHONE)
    fun theErrorDialogScrollsToItsLastLineOnAShortScreen() {
        show(failed(DeleteAccountStep.None).copy(error = DeleteAccountError.SecondFactorExpired))
        compose.onNodeWithTag(MORE_BELOW).assertExists()
        compose.onNodeWithText(FINISHES).performScrollTo().assertFullyShown()
    }

    private fun show(state: DeleteAccountUiState) {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { TallyTheme(false) { DeleteAccountDialogs(state, NoOpDeleteActions) } }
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
        const val MORE_ABOVE = "delete_account_more_above"
        const val MORE_BELOW = "delete_account_more_below"
    }
}
