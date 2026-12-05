package dk.bjarkebjarke.tally.account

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
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * M1-22.3 goldens of the change password screen (AUTH-11, wireframe 32): the empty form, each field error, and each
 * error under the form (needs a connection among them), each in light and dark in English and Danish and in Danish
 * light at 200 % font scale (owner decision Q3 A).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangePasswordScreenScreenshotTest(
    private val name: String,
    private val state: ChangePasswordUiState,
    private val locale: String,
    private val dark: Boolean,
    private val fontScale: Float,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+$locale-w360dp-h640dp-xhdpi")
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = fontScale)) {
                TallyTheme(dark) { ChangePasswordScreen(state, {}, ChangePasswordEdits({}, {}, {}, {}, {})) }
            }
        }
        val theme = if (dark) "dark" else "light"
        val font = if (fontScale == 2f) "_font200" else ""
        compose.onRoot().captureGolden("ChangePassword${name}_${locale}_$theme$font.png")
    }

    companion object {
        private val TYPED = ChangePasswordUiState(currentPassword = "old password 1", newPassword = "a new password 2")
        private val STATES =
            mapOf(
                "Empty" to ChangePasswordUiState(),
                "WrongPassword" to TYPED.copy(currentWrong = true),
                "TooShort" to TYPED.copy(newPassword = "too short", newTooShort = true),
                "NeedsConnection" to TYPED.copy(error = ChangePasswordError.NeedsConnection),
                "TooManyAttempts" to TYPED.copy(error = ChangePasswordError.TooManyAttempts),
                "Failed" to TYPED.copy(error = ChangePasswordError.Failed),
            )

        // Name, state, locale, dark, font scale: light and dark in en and da, and da light at 200 %.
        @JvmStatic
        @Parameters(name = "{0} {2} dark={3} font={4}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) ->
                listOf(
                    arrayOf(name, state, "en", false, 1f),
                    arrayOf(name, state, "en", true, 1f),
                    arrayOf(name, state, "da", false, 1f),
                    arrayOf(name, state, "da", true, 1f),
                    arrayOf(name, state, "da", false, 2f),
                )
            }
    }
}
