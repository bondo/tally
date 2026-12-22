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

// trace: M2-133 AUTH-03.2

/**
 * M2-133 goldens of the "Sign out?" question of an unfinished account deletion, with its three buttons, over the
 * Account screen: light and dark in English and Danish, and both at 200 % font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignOutQuestionScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("SignOutDeletionUnfinished_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("SignOutDeletionUnfinished_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("SignOutDeletionUnfinished_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("SignOutDeletionUnfinished_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() =
        capture("SignOutDeletionUnfinished_da_light_font200.png", dark = false, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScale() =
        capture("SignOutDeletionUnfinished_en_dark_font200.png", dark = true, FONT_SCALE_200)

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) {
                AccountScreen(
                    AccountUiState(
                        AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true),
                        question = SignOutQuestion.DeletionUnfinished,
                    ),
                    noOpAccountActions(),
                    YourNameUiState("Sam Jensen"),
                    YourNameActions({}, {}, {}, {}),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                )
            }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot()).assertCountEquals(2)
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
    }
}
