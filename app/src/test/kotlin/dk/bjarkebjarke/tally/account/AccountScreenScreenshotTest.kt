package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.noOpAccountActions
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-140 AUTH-09.4
// trace: M2-181
// trace: M2-181.1

/**
 * M1-123 goldens of the Account screen (wireframe 18) hosted in TallyApp, opened with the home avatar: light and dark
 * in English and Danish and Danish light at 200 % font scale (owner decision Q3 A). A password account, so the screen
 * has "Change password" (M1-22.3). M2-140 adds the screen with two-step verification on, where the row reads
 * "Turn off" (AUTH-09.4). M2-181: the version and the household are those of wireframe 18.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("AccountScreen_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("AccountScreen_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("AccountScreen_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("AccountScreen_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() = capture("AccountScreen_da_light_font200.png", dark = false, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScale() = capture("AccountScreen_en_dark_font200.png", dark = true, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun twoStepOnEnglishLight() = capture("AccountScreenTwoStepOn_en_light.png", dark = false, twoStepOn = true)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun twoStepOnEnglishDark() = capture("AccountScreenTwoStepOn_en_dark.png", dark = true, twoStepOn = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun twoStepOnDanishLight() = capture("AccountScreenTwoStepOn_da_light.png", dark = false, twoStepOn = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun twoStepOnDanishDark() = capture("AccountScreenTwoStepOn_da_dark.png", dark = true, twoStepOn = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun twoStepOnDanishLightAt200PercentFontScale() =
        capture("AccountScreenTwoStepOn_da_light_font200.png", dark = false, twoStepOn = true, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun twoStepOnEnglishDarkAt200PercentFontScale() =
        capture("AccountScreenTwoStepOn_en_dark_font200.png", dark = true, twoStepOn = true, fontScale = 2f)

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
        twoStepOn: Boolean = false,
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides
                    Density(
                        LocalDensity.current.density,
                        fontScale ?: LocalDensity.current.fontScale,
                    ),
            ) {
                TallyAppNoOps(
                    StartUiState.Ready(StartStep.Home),
                    darkTheme = dark,
                    account = { onBack, _, _, _ ->
                        AccountScreen(
                            AccountUiState(PROFILE),
                            noOpAccountActions(onBack),
                            YourNameUiState(PROFILE.name),
                            YourNameActions({}, {}, {}, {}),
                            deleteActions = NoOpDeleteActions,
                            exportActions = NoOpExportActions,
                            twoStepOn = twoStepOn,
                            version = "1.0",
                            household = HouseholdRow.Named("Vestergade 12"),
                        )
                    },
                    avatarInitial = { initialOf(PROFILE) },
                )
            }
        }
        compose
            .onNodeWithContentDescription(
                RuntimeEnvironment.getApplication().getString(R.string.account_open),
            ).performClick()
        compose.waitForIdle()
        compose.onRoot().captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        val PROFILE = AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)
    }
}
