package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.R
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

// trace: M2-381.1 AUTH-03.1

/**
 * M2-381.1 goldens of Account while a sign-out has taken long, scrolled to the "Sign out" row: light and dark in
 * English and Danish, and Danish light and English dark at 200 % font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignOutStillGoingScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("SignOutStillGoing_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("SignOutStillGoing_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("SignOutStillGoing_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("SignOutStillGoing_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE", fontScale = 2f)
    fun danishLightAt200PercentFontScale() = capture("SignOutStillGoing_da_light_font200.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE", fontScale = 2f)
    fun englishDarkAt200PercentFontScale() = capture("SignOutStillGoing_en_dark_font200.png", dark = true)

    private fun capture(
        fileName: String,
        dark: Boolean,
    ) {
        compose.setContent {
            TallyTheme(dark) {
                AccountScreen(
                    AccountUiState(
                        AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true),
                        signingOut = true,
                        takingLong = true,
                    ),
                    noOpAccountActions(),
                    YourNameUiState("Sam Jensen"),
                    YourNameActions({}, {}, {}, {}),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                    version = "1.0",
                )
            }
        }
        // The row under "Sign out" too, so that the whole text is above the fold.
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.account_delete)).performScrollTo()
        compose.onRoot().captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
    }
}
