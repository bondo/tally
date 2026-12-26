package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.drawnText
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-32.6 AUTH-04.2

/** M1-32.6 (AUTH-04, wireframes 19 and 38, the password prompt): the Delete account dialogs, en and da. */
@RunWith(RobolectricTestRunner::class)
class DeleteAccountDialogsTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(state: DeleteAccountUiState) =
        compose.setContent {
            TallyTheme(false) {
                DeleteAccountDialogs(
                    state,
                    DeleteAccountActions(
                        onCancel = { calls += "cancel" },
                        onConfirm = { calls += "confirm" },
                        onPassword = { calls += "password:$it" },
                        onSubmit = { calls += "submit" },
                        onTogglePassword = { calls += "toggle" },
                        onGoToHousehold = { calls += "household" },
                    ),
                )
            }
        }

    private val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val running = "Deleting your account. This can take a few minutes."

    // trace: M2-316
    @Test
    @Config(qualifiers = "en")
    fun aRunningDeletionSaysSoAtTheConfirmInPlaceOfTheWarning() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Confirm, busy = true, deleting = true))
        compose.onNodeWithText(running).assert(announced)
        compose.onNodeWithText("This cannot be undone.", substring = true).assertDoesNotExist()
    }

    // trace: M2-316
    @Test
    @Config(qualifiers = "da")
    fun aRunningDeletionSaysSoAtThePasswordPromptInPlaceOfTheNote() {
        show(
            DeleteAccountUiState(step = DeleteAccountStep.Password, password = "hunter2", busy = true, deleting = true),
        )
        compose.onNodeWithText("Din konto slettes. Det kan tage nogle få minutter.").assert(announced)
        compose.onNodeWithText("først logge ind igen", substring = true).assertDoesNotExist()
    }

    // trace: M2-316
    @Test
    @Config(qualifiers = "en")
    fun theStartsRetryOfADeletionSaysItRuns() {
        val error = DeleteAccountError.Failed
        show(DeleteAccountUiState(error = error, required = true, busy = true, deleting = true))
        compose.onNodeWithText(running).assert(announced)
        compose.onNodeWithText("Could not delete your account. Try again.").assertDoesNotExist()
    }

    // trace: M2-316
    @Test
    @Config(qualifiers = "en")
    fun nothingSaysADeletionRunsBeforeItIsStarted() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password))
        compose.onNodeWithText(running).assertDoesNotExist()
    }

    // trace: M2-316
    @Test
    @Config(qualifiers = "en")
    fun whileTheSignInIsStillAskedForNothingSaysADeletionRuns() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Confirm, busy = true))
        compose.onNodeWithText(running).assertDoesNotExist()
        compose.onNodeWithText("This cannot be undone.", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noStepShowsNothing() {
        show(DeleteAccountUiState())
        compose.onNodeWithText("Delete your account?").assertDoesNotExist()
        compose.onNodeWithText("Delete account").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun wireframe19AsksAndItsButtonsCallBack() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Confirm))
        compose.onNodeWithText("Delete your account?").assertExists()
        compose
            .onNodeWithText(
                "Your account and every list you created, private and shared, are deleted. " +
                    "Household members lose the lists you shared. This cannot be undone.",
            ).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Delete account").performClick()
        calls shouldBe listOf("cancel", "confirm")
    }

    @Test
    @Config(qualifiers = "da")
    fun wireframe19InDanish() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Confirm))
        compose.onNodeWithText("Slet din konto?").assertExists()
        compose.onNodeWithText("Annuller").assertExists()
        compose.onNodeWithText("Slet konto").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun wireframe38TellsTheOwnerToTransferFirstAndGoesToTheHousehold() {
        show(DeleteAccountUiState(step = DeleteAccountStep.TransferFirst))
        compose.onNodeWithText("Transfer ownership first").assertExists()
        compose.onNodeWithText("Delete account").assertDoesNotExist()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("Go to household").performClick()
        calls shouldBe listOf("cancel", "household")
    }

    @Test
    @Config(qualifiers = "da")
    fun wireframe38InDanish() {
        show(DeleteAccountUiState(step = DeleteAccountStep.TransferFirst))
        compose.onNodeWithText("Overdrag ejerskab først").assertExists()
        compose.onNodeWithText("Gå til husstanden").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun thePasswordPromptTypesShowsAndSubmits() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password))
        compose.onNode(hasSetTextAction()).performTextInput("x")
        compose.onNodeWithContentDescription("Show current password").performClick()
        compose.onNodeWithText("Delete account").performClick()
        calls shouldBe listOf("password:x", "toggle", "submit")
    }

    @Test
    @Config(qualifiers = "en")
    fun thePasswordIsHiddenUntilShown() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password, password = "x"))
        compose.onNode(hasSetTextAction()).drawnText() shouldBe "\u2022"
        compose.onNodeWithContentDescription("Show current password").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theShownPasswordIsReadable() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password, password = "x", passwordShown = true))
        compose.onNode(hasSetTextAction()).drawnText() shouldBe "x"
        compose.onNodeWithContentDescription("Hide current password").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun aWrongPasswordMarksTheFieldInDanish() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password, passwordWrong = true))
        compose.onNodeWithText("Forkert adgangskode.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun busyWaitsEveryButton() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password, busy = true))
        compose.onNodeWithText("Delete account").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun eachErrorHasItsText() {
        val texts =
            mapOf(
                DeleteAccountError.NeedsConnection to "This needs a connection",
                DeleteAccountError.Failed to "Could not delete your account. Try again.",
                DeleteAccountError.WrongAccount to "That is not the Google account you signed in with.",
                DeleteAccountError.SignInAgain to "For your safety, sign in again, then delete your account.",
                DeleteAccountError.TooManyAttempts to "Too many attempts, try again later",
                DeleteAccountError.SecondFactorExpired to
                    "Two-step verification was not finished, so the deletion did not go on. Try again.",
            )
        texts.keys shouldBe DeleteAccountError.entries.toSet()
        var error by mutableStateOf(DeleteAccountError.NeedsConnection)
        compose.setContent {
            TallyTheme(false) {
                DeleteAccountDialogs(
                    DeleteAccountUiState(step = DeleteAccountStep.Confirm, error = error),
                    DeleteAccountActions({}, {}, {}, {}, {}, {}),
                )
            }
        }
        texts.forEach { (e, text) ->
            error = e
            compose.waitForIdle()
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun theKeptMarkerAddsThatTheDeletionFinishesAtTheNextStart() {
        show(
            DeleteAccountUiState(
                step = DeleteAccountStep.Confirm,
                error = DeleteAccountError.Failed,
                finishesAtNextStart = true,
            ),
        )
        compose.onNodeWithText("The deletion finishes the next time you open Tally.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedCheckShowsItsErrorAloneWithOk() {
        show(DeleteAccountUiState(error = DeleteAccountError.NeedsConnection))
        compose.onNodeWithText("This needs a connection").assertExists()
        compose.onNodeWithText("OK").performClick()
        calls shouldBe listOf("cancel")
    }

    /** M1-32.8: the start's finish of a deletion cannot be cancelled; its error dialog's button tries again. */
    @Test
    @Config(qualifiers = "en")
    fun aRequiredPasswordPromptHasNoCancel() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Password, required = true))
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithText("Delete account").assertExists()
    }

    /** R1-05 of #711: a Google account's confirm at the start cannot be cancelled either. */
    @Test
    @Config(qualifiers = "en")
    fun aRequiredConfirmHasNoCancel() {
        show(DeleteAccountUiState(step = DeleteAccountStep.Confirm, required = true))
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithText("Delete account").performClick()
        calls shouldBe listOf("confirm")
    }

    @Test
    @Config(qualifiers = "en")
    fun aBusyRequiredErrorDisablesTryAgain() {
        show(DeleteAccountUiState(error = DeleteAccountError.Failed, required = true, busy = true))
        compose.onNodeWithText("Try again").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun aRequiredErrorOffersATryAgain() {
        show(DeleteAccountUiState(error = DeleteAccountError.Failed, required = true))
        compose.onNodeWithText("OK").assertDoesNotExist()
        compose.onNodeWithText("Try again").performClick()
        calls shouldBe listOf("cancel")
    }

    @Test
    @Config(qualifiers = "da")
    fun aRequiredErrorOffersATryAgainInDanish() {
        show(DeleteAccountUiState(error = DeleteAccountError.Failed, required = true))
        compose.onNodeWithText("Prøv igen").assertExists()
    }
}
