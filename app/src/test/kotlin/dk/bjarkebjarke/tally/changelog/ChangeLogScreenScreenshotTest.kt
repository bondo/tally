package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.home.Heard
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M3-24.5.8 LIST-08.1 LIST-08.3 LIST-08.4 LIST-08.5 LIST-08.6 LIST-08.7 LIST-08.8 LIST-08.9
// trace: M3-24.5.8 LIST-08.10 LIST-08.12

/**
 * M3-24.5.8 goldens of wireframes 58 to 69 and 71: light and dark in en and da, and da light at 200 % (of 58: that is
 * wireframe 70). The unfolded runs are unfolded first.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangeLogScreenScreenshotTest(
    private val name: String,
    private val case: ChangeLogGolden,
    private val locale: String,
    private val dark: Boolean,
    private val fontScale: Float,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        val large = fontScale == 2f
        val height = if (large) case.heightAt200 else case.height
        RuntimeEnvironment.setQualifiers("+$locale-w360dp-h${height}dp-xhdpi")
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        // The message of "Show older" goes by itself, so its picture is taken while it shows.
        compose.mainClock.autoAdvance = case.tap != null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = fontScale)) {
                TallyTheme(dark) {
                    ChangeLogScreen(case.state, case.list, NAMES, ZONE, TODAY, Heard(), {}, {}, {}, {})
                }
            }
        }
        // The accessibility action, not a touch: no press is left in the picture.
        case.tap?.let { compose.onNodeWithText(it, substring = true).performSemanticsAction(SemanticsActions.Expand) }
        if (case.tap == null) compose.mainClock.advanceTimeBy(SETTLE_MS)
        val theme = if (dark) "dark" else "light"
        val font = if (large) "_font200" else ""
        compose.onRoot().captureGolden("ChangeLog${name}_${locale}_$theme$font.png")
    }

    companion object {
        private const val SETTLE_MS = 1_000L

        @JvmStatic
        @Parameters(name = "{0} {2} dark={3} font={4}")
        fun parameters(): List<Array<Any>> =
            CHANGE_LOG_GOLDENS.flatMap { (name, case) ->
                VARIANTS.map { (l, d, f) -> arrayOf(name, case, l, d, f) }
            }

        private val VARIANTS =
            listOf(Triple("en", false, 1f), Triple("en", true, 1f), Triple("da", false, 1f), Triple("da", true, 1f)) +
                Triple("da", false, 2f)
    }
}
