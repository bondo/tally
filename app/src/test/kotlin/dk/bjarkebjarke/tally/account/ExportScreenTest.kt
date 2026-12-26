package dk.bjarkebjarke.tally.account

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.export.ExportFile
import dk.bjarkebjarke.tally.domain.export.ExportFormat
import dk.bjarkebjarke.tally.noOpAccountActions
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

// trace: M2-28

/** M2-28 (L17): Account's "Export lists" row, the JSON or CSV choice and the messages, in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class ExportScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions =
        ExportActions(
            onStart = { calls += "start" },
            onCancel = { calls += "cancel" },
            onChoose = { calls += "choose:$it" },
            onMessageShown = { calls += "shown" },
        )

    private fun show(state: ExportUiState = ExportUiState()) =
        compose.setContent {
            TallyTheme(false) {
                AccountScreen(
                    AccountUiState(AccountProfile("Sam Jensen", "sam@example.com")),
                    noOpAccountActions(),
                    YourNameUiState(),
                    YourNameActions({}, {}, {}, {}),
                    exporting = state,
                    exportActions = actions,
                    deleteActions = NoOpDeleteActions,
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun theRowStartsTheExport() {
        show()
        compose.onNodeWithText("Export lists").performScrollTo().performClick()
        calls shouldBe listOf("start")
    }

    @Test
    @Config(qualifiers = "da")
    fun theRowIsDanish() {
        show()
        compose.onNodeWithText("Eksportér lister").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theChoiceOffersJsonAndCsvAndCancel() {
        show(ExportUiState(choosing = true))
        compose.onNodeWithText("JSON").performClick()
        compose.onNodeWithText("CSV (spreadsheet)").performClick()
        compose.onNodeWithText("Cancel").performClick()
        calls shouldBe listOf("choose:${ExportFormat.Json}", "choose:${ExportFormat.Csv}", "cancel")
    }

    @Test
    @Config(qualifiers = "da")
    fun theChoiceIsDanish() {
        show(ExportUiState(choosing = true))
        compose.onNodeWithText("CSV (regneark)").assertIsDisplayed()
        compose.onNodeWithText("Annuller").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun whileTheReadRunsTheRowWaitsAndSaysSo() {
        show(ExportUiState(working = true))
        compose.onNodeWithText("Reading your lists…").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aReadyFileDrawsNoDialog() {
        show(ExportUiState(ready = ExportFile("tally-export.json", "application/json", "{}")))
        compose.onNodeWithText("JSON").assertDoesNotExist()
    }

    private fun saysOnce(
        message: ExportMessage,
        text: String,
    ) {
        show(ExportUiState(message = message))
        compose.onNodeWithText(text).assertIsDisplayed()
        calls shouldBe listOf("shown")
    }

    @Test
    @Config(qualifiers = "en")
    fun offlineSaysItNeedsAConnection() = saysOnce(ExportMessage.NeedsConnection, "This needs a connection")

    @Test
    @Config(qualifiers = "en")
    fun aFailedReadIsSaid() = saysOnce(ExportMessage.Failed, "Could not read your lists. Try again.")

    @Test
    @Config(qualifiers = "en")
    fun aSavedFileIsSaid() = saysOnce(ExportMessage.Saved, "Lists exported")

    @Test
    @Config(qualifiers = "en")
    fun aFailedSaveIsSaid() = saysOnce(ExportMessage.SaveFailed, "Could not save the file")

    @Test
    @Config(qualifiers = "da")
    fun theSavedMessageIsDanish() {
        show(ExportUiState(message = ExportMessage.Saved))
        compose.onNodeWithText("Listerne er eksporteret").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theRowIsDisabledWhileTheReadRuns() {
        show(ExportUiState(working = true))
        compose.onNodeWithText("Export lists").performScrollTo().assertIsNotEnabled()
    }

    // trace: M2-340

    @Test
    @Config(qualifiers = "en")
    fun theReadCanBeCancelled() {
        show(ExportUiState(working = true))
        compose.onNodeWithText("Cancel").performClick()
        calls shouldBe listOf("cancel")
    }

    @Test
    @Config(qualifiers = "da")
    fun theCancelOfTheReadIsDanish() {
        show(ExportUiState(working = true))
        compose.onNodeWithText("Annuller").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun backCancelsTheRead() {
        show(ExportUiState(working = true))
        compose.onNodeWithText("Reading your lists…").assertIsDisplayed()
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
        calls shouldBe listOf("cancel")
    }

    @Test
    @Config(qualifiers = "en")
    fun aTapBesideTheReadingDialogDoesNotCancelTheRead() {
        show(ExportUiState(working = true))
        compose.onNodeWithText("Reading your lists…").assertIsDisplayed()
        compose.runOnUiThread {
            val dialog = ShadowDialog.getLatestDialog()
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val tap = MotionEvent.obtain(now, now, action, -20f, -20f, 0)
                dialog.onTouchEvent(tap)
                tap.recycle()
            }
        }
        compose.waitForIdle()
        calls shouldBe emptyList()
    }
}
