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
 * M1-39.4 goldens of "Edit your name" (wireframe 43) over the Account screen, in light and dark in English and Danish
 * and in Danish light at 200 % font scale (owner decision Q3 A).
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
                    AccountUiState(AccountProfile("Sam Jensen", "sam@example.com")),
                    AccountActions({}, {}, {}, {}, {}, {}),
                    YourNameUiState("Sam Jensen", NameEdit("Sam Jensen")),
                    YourNameActions({}, {}, {}, {}),
                )
            }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
    }
}
