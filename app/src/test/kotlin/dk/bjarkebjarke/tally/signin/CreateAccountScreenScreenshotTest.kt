package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.NameError
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M2-218.1.1

/**
 * M1-143.1 goldens of wireframe 26 (#461): the empty form, every field error and a form error, light and dark in
 * en and da, da light and en dark at 200 % (M2-75).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CreateAccountScreenScreenshotTest(
    private val name: String,
    private val state: CreateAccountUiState,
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
                TallyTheme(dark) { CreateAccountScreen(state, {}, CreateAccountEdits({}, {}, {}, {}, {})) }
            }
        }
        val theme = if (dark) "dark" else "light"
        val font = if (fontScale == 2f) "_font200" else ""
        compose.onRoot().captureGolden("CreateAccount${name}_${locale}_$theme$font.png")
    }

    companion object {
        private val TYPED =
            CreateAccountUiState(name = "Sam Jensen", email = "sam@example.com", password = "a password 1")
        private val STATES =
            mapOf(
                "Empty" to CreateAccountUiState(),
                "FieldErrors" to
                    CreateAccountUiState(
                        name = " ",
                        email = "sam@",
                        password = "short",
                        nameError = NameError.Empty,
                        emailInvalid = true,
                        passwordTooShort = true,
                    ),
                "TooManyAttempts" to TYPED.copy(error = CreateAccountError.TooManyAttempts),
                "Failed" to TYPED.copy(error = CreateAccountError.Failed, passwordVisible = true),
            )

        @JvmStatic
        @Parameters(name = "{0} {2} dark={3} font={4}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> VARIANTS.map { (l, d, f) -> arrayOf(name, state, l, d, f) } }

        private val VARIANTS =
            listOf(Triple("en", false, 1f), Triple("en", true, 1f), Triple("da", false, 1f), Triple("da", true, 1f)) +
                Triple("da", false, 2f) + Triple("en", true, 2f)
    }
}
