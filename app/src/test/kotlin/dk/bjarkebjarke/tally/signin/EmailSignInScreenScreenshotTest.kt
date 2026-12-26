package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-140 goldens of the email sign-in screen: wireframe 24 (wrong email or password, in both Google switch states,
 * M1-86) and 25 (too many attempts), light and dark in English and Danish, and one Danish light golden of each at 200 %
 * font scale. Same small fixed device as SignInScreenScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmailSignInScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongEnglishLight() = capture("EmailSignInWrong_en_light.png", WRONG, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongEnglishDark() = capture("EmailSignInWrong_en_dark.png", WRONG, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongDanishLight() = capture("EmailSignInWrong_da_light.png", WRONG, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongDanishDark() = capture("EmailSignInWrong_da_dark.png", WRONG, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongDanishLightAt200PercentFontScale() =
        capture("EmailSignInWrong_da_light_font200.png", WRONG, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongEnglishDarkAt200PercentFontScale() =
        capture("EmailSignInWrong_en_dark_font200.png", WRONG, dark = true, fontScale = FONT_SCALE_200)

    // M1-86: the switch off drops the Google sentence.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongGoogleOffEnglishLight() =
        capture("EmailSignInWrongGoogleOff_en_light.png", WRONG, dark = false, googleEnabled = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongGoogleOffDanishLight() =
        capture("EmailSignInWrongGoogleOff_da_light.png", WRONG, dark = false, googleEnabled = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongGoogleOffEnglishDark() =
        capture("EmailSignInWrongGoogleOff_en_dark.png", WRONG, dark = true, googleEnabled = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongGoogleOffDanishDark() =
        capture("EmailSignInWrongGoogleOff_da_dark.png", WRONG, dark = true, googleEnabled = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun wrongGoogleOffDanishLightAt200PercentFontScale() =
        capture(
            "EmailSignInWrongGoogleOff_da_light_font200.png",
            WRONG,
            dark = false,
            googleEnabled = false,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun wrongGoogleOffEnglishDarkAt200PercentFontScale() =
        capture(
            "EmailSignInWrongGoogleOff_en_dark_font200.png",
            WRONG,
            dark = true,
            googleEnabled = false,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun tooManyEnglishLight() = capture("EmailSignInTooMany_en_light.png", TOO_MANY, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun tooManyEnglishDark() = capture("EmailSignInTooMany_en_dark.png", TOO_MANY, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun tooManyDanishLight() = capture("EmailSignInTooMany_da_light.png", TOO_MANY, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun tooManyDanishDark() = capture("EmailSignInTooMany_da_dark.png", TOO_MANY, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun tooManyDanishLightAt200PercentFontScale() =
        capture("EmailSignInTooMany_da_light_font200.png", TOO_MANY, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun tooManyEnglishDarkAt200PercentFontScale() =
        capture("EmailSignInTooMany_en_dark_font200.png", TOO_MANY, dark = true, fontScale = FONT_SCALE_200)

    // trace: M2-314 AUTH-09.3

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun codeStepEndedEnglishLight() = capture("EmailSignInCodeStepEnded_en_light.png", CODE_STEP_ENDED, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun codeStepEndedEnglishDark() = capture("EmailSignInCodeStepEnded_en_dark.png", CODE_STEP_ENDED, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun codeStepEndedDanishLight() = capture("EmailSignInCodeStepEnded_da_light.png", CODE_STEP_ENDED, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun codeStepEndedDanishDark() = capture("EmailSignInCodeStepEnded_da_dark.png", CODE_STEP_ENDED, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun codeStepEndedDanishLightAt200PercentFontScale() =
        capture(
            "EmailSignInCodeStepEnded_da_light_font200.png",
            CODE_STEP_ENDED,
            dark = false,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun codeStepEndedEnglishDarkAt200PercentFontScale() =
        capture(
            "EmailSignInCodeStepEnded_en_dark_font200.png",
            CODE_STEP_ENDED,
            dark = true,
            fontScale = FONT_SCALE_200,
        )

    private fun capture(
        fileName: String,
        state: EmailSignInUiState,
        dark: Boolean,
        googleEnabled: Boolean = true,
        fontScale: Float? = null,
    ) {
        compose.setContent {
            WithFontScale(fontScale) {
                TallyTheme(dark) {
                    EmailSignInScreen(
                        state,
                        EmailSignInActions({}, {}, {}),
                        EmailSignInEdits({}, {}, {}, {}),
                        googleEnabled = googleEnabled,
                    )
                }
            }
        }
        compose.onRoot().captureGolden(fileName)
    }

    @Composable
    private fun WithFontScale(
        fontScale: Float?,
        content: @Composable () -> Unit,
    ) {
        if (fontScale == null) {
            content()
        } else {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale),
                content = content,
            )
        }
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
        val WRONG =
            EmailSignInUiState(
                email = "sam@example.com",
                password = "secret",
                error = EmailSignInError.WrongEmailOrPassword,
            )
        val TOO_MANY =
            EmailSignInUiState(
                email = "sam@example.com",
                password = "secret",
                error = EmailSignInError.TooManyAttempts,
            )
        val CODE_STEP_ENDED =
            EmailSignInUiState(email = "sam@example.com", error = EmailSignInError.CodeStepEnded)
    }
}
