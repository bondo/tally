package dk.bjarkebjarke.tally.account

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
 * M1-39.4 goldens of "Edit your name" (wireframe 43) over the Account screen, as opened and with the needs-a-connection
 * message, in light and dark in English and Danish and in Danish light at 200 % font scale (owner decision Q3 A).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class YourNameDialogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("EditName_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("EditName_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("EditName_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("EditName_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() =
        capture("EditName_da_light_font200.png", dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScale() =
        capture("EditName_en_dark_font200.png", dark = true, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun messageEnglishLight() = capture("EditNameMessage_en_light.png", dark = false, edit = MESSAGE)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun messageEnglishDark() = capture("EditNameMessage_en_dark.png", dark = true, edit = MESSAGE)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun messageDanishLight() = capture("EditNameMessage_da_light.png", dark = false, edit = MESSAGE)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun messageDanishDark() = capture("EditNameMessage_da_dark.png", dark = true, edit = MESSAGE)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun messageDanishLightAt200PercentFontScale() =
        capture("EditNameMessage_da_light_font200.png", dark = false, fontScale = FONT_SCALE_200, edit = MESSAGE)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun messageEnglishDarkAt200PercentFontScale() =
        capture("EditNameMessage_en_dark_font200.png", dark = true, fontScale = FONT_SCALE_200, edit = MESSAGE)

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
        edit: NameEdit = NameEdit("Sam Jensen"),
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) {
                AccountScreen(
                    AccountUiState(AccountProfile("Sam Jensen", "sam@example.com")),
                    noOpAccountActions(),
                    YourNameUiState("Sam Jensen", edit),
                    YourNameActions({}, {}, {}, {}),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                )
            }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f

        /** After "Save" with no connection: the message under the field, the typed name kept. */
        val MESSAGE = NameEdit("Sammy", message = NameEditMessage.NeedsConnection)
    }
}
