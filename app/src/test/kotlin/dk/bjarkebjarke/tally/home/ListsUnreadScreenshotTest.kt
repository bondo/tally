package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M2-152 LIST-01.3

/**
 * M2-152 goldens of the Lists screen when the lists could not be read, in the six cases of [GoldenCases.online]
 * (en and da, light and dark, 200 % font).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListsUnreadScreenshotTest(
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent {
            TallyTheme(case.dark) {
                HomeScreenNoOps(
                    state = ListsUiState.Loaded(emptyList(), failed = true),
                    avatarInitial = "S",
                    onAccount = {},
                )
            }
        }
        compose.onRoot().captureGolden(case.fileName("ListsUnread"))
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun parameters(): List<Array<Any>> = GoldenCases.online.map { arrayOf(it) }
    }
}
