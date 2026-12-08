package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-32.6.1 goldens of the Delete account dialogs over the Account screen: the confirm (wireframe 19), transfer first
 * (wireframe 38) and the password prompt with a wrong password and the failure message, in light and dark in English
 * and Danish and in Danish light at 200 % font scale (owner decision Q3 A).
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
    fun passwordEnglishLight() = capture("DeleteAccountPassword_en_light.png", dark = false, PASSWORD)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun passwordEnglishDark() = capture("DeleteAccountPassword_en_dark.png", dark = true, PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun passwordDanishLight() = capture("DeleteAccountPassword_da_light.png", dark = false, PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun passwordDanishDark() = capture("DeleteAccountPassword_da_dark.png", dark = true, PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun passwordDanishLightAt200PercentFontScale() =
        capture("DeleteAccountPassword_da_light_font200.png", dark = false, PASSWORD, FONT_SCALE_200)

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
                    AccountActions({}, {}, {}, {}, {}, {}),
                    YourNameUiState("Sam Jensen", NameEdit("Sam Jensen")),
                    YourNameActions({}, {}, {}, {}),
                    deleting = deleting,
                )
            }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f

        val CONFIRM = DeleteAccountUiState(step = DeleteAccountStep.Confirm)
        val TRANSFER = DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)

        /** A wrong password typed, shown as dots, and the failure with the deletion finishing at the next start. */
        val PASSWORD =
            DeleteAccountUiState(
                step = DeleteAccountStep.Password,
                password = "hunter2",
                passwordWrong = true,
                error = DeleteAccountError.Failed,
                finishesAtNextStart = true,
            )
    }
}
