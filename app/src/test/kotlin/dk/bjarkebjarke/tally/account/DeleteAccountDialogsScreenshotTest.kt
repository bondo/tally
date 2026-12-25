package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.noOpAccountActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-32.6.1 goldens of the Delete account dialogs over the Account screen: the confirm (wireframe 19), transfer first
 * (wireframe 38) and the password prompt with a wrong password, after a failed run and while the deletion runs
 * (M2-316), in light and dark in English and Danish and in Danish light at 200 % font scale (owner decision Q3 A).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeleteAccountDialogsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun confirmEnglishLight() = capture("DeleteAccountConfirm_en_light.png", dark = false, CONFIRM)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun confirmEnglishDark() = capture("DeleteAccountConfirm_en_dark.png", dark = true, CONFIRM)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun confirmDanishLight() = capture("DeleteAccountConfirm_da_light.png", dark = false, CONFIRM)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun confirmDanishDark() = capture("DeleteAccountConfirm_da_dark.png", dark = true, CONFIRM)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun confirmDanishLightAt200PercentFontScale() =
        capture("DeleteAccountConfirm_da_light_font200.png", dark = false, CONFIRM, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun confirmEnglishDarkAt200PercentFontScale() =
        capture("DeleteAccountConfirm_en_dark_font200.png", dark = true, CONFIRM, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun transferEnglishLight() = capture("DeleteAccountTransfer_en_light.png", dark = false, TRANSFER)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun transferEnglishDark() = capture("DeleteAccountTransfer_en_dark.png", dark = true, TRANSFER)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun transferDanishLight() = capture("DeleteAccountTransfer_da_light.png", dark = false, TRANSFER)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun transferDanishDark() = capture("DeleteAccountTransfer_da_dark.png", dark = true, TRANSFER)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun transferDanishLightAt200PercentFontScale() =
        capture("DeleteAccountTransfer_da_light_font200.png", dark = false, TRANSFER, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun transferEnglishDarkAt200PercentFontScale() =
        capture("DeleteAccountTransfer_en_dark_font200.png", dark = true, TRANSFER, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongPasswordEnglishLight() = capture("DeleteAccountPasswordWrong_en_light.png", dark = false, WRONG_PASSWORD)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongPasswordEnglishDark() = capture("DeleteAccountPasswordWrong_en_dark.png", dark = true, WRONG_PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongPasswordDanishLight() = capture("DeleteAccountPasswordWrong_da_light.png", dark = false, WRONG_PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongPasswordDanishDark() = capture("DeleteAccountPasswordWrong_da_dark.png", dark = true, WRONG_PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongPasswordDanishLightAt200PercentFontScale() =
        capture("DeleteAccountPasswordWrong_da_light_font200.png", dark = false, WRONG_PASSWORD, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongPasswordEnglishDarkAt200PercentFontScale() =
        capture("DeleteAccountPasswordWrong_en_dark_font200.png", dark = true, WRONG_PASSWORD, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun failedEnglishLight() = capture("DeleteAccountFailed_en_light.png", dark = false, FAILED)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun failedEnglishDark() = capture("DeleteAccountFailed_en_dark.png", dark = true, FAILED)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun failedDanishLight() = capture("DeleteAccountFailed_da_light.png", dark = false, FAILED)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun failedDanishDark() = capture("DeleteAccountFailed_da_dark.png", dark = true, FAILED)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun failedDanishLightAt200PercentFontScale() =
        capture("DeleteAccountFailed_da_light_font200.png", dark = false, FAILED, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun failedEnglishDarkAt200PercentFontScale() =
        capture("DeleteAccountFailed_en_dark_font200.png", dark = true, FAILED, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun runningEnglishLight() = capture("DeleteAccountRunning_en_light.png", dark = false, RUNNING)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun runningEnglishDark() = capture("DeleteAccountRunning_en_dark.png", dark = true, RUNNING)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun runningDanishLight() = capture("DeleteAccountRunning_da_light.png", dark = false, RUNNING)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun runningDanishDark() = capture("DeleteAccountRunning_da_dark.png", dark = true, RUNNING)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun runningDanishLightAt200PercentFontScale() =
        capture("DeleteAccountRunning_da_light_font200.png", dark = false, RUNNING, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun runningEnglishDarkAt200PercentFontScale() =
        capture("DeleteAccountRunning_en_dark_font200.png", dark = true, RUNNING, FONT_SCALE_200)

    private fun capture(
        fileName: String,
        dark: Boolean,
        deleting: DeleteAccountUiState,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) {
                AccountScreen(
                    AccountUiState(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
                    noOpAccountActions(),
                    YourNameUiState("Sam Jensen"),
                    YourNameActions({}, {}, {}, {}),
                    deleting = deleting,
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                )
            }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog (not a second dialog).
        compose.onAllNodes(isRoot()).assertCountEquals(2)
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f

        val CONFIRM = DeleteAccountUiState(step = DeleteAccountStep.Confirm)
        val TRANSFER = DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)

        /** A wrong password typed, shown as dots, and the field's error: the prompt after a refused password. */
        val WRONG_PASSWORD =
            DeleteAccountUiState(step = DeleteAccountStep.Password, password = "hunter2", passwordWrong = true)

        /** The deletion runs, from the password prompt. */
        val RUNNING =
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                password = "hunter2",
                busy = true,
                deleting = true,
            )

        /** The prompt after a failed run, with the deletion finishing at the next start. */
        val FAILED =
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                password = "hunter2",
                error = DeleteAccountError.Failed,
                finishesAtNextStart = true,
            )
    }
}
