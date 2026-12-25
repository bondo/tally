package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M2-269.1.1 LIST-01.9 LIST-01.10

/**
 * Goldens of the Lists screen with the notice that some lists could not be loaded (wireframes 54 and 56) in the six
 * cases of [GoldenCases.online], and while it retries (wireframe 55).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListsPartialScreenshotTest(
    private val case: GoldenCase,
    private val retrying: Boolean,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        val rows =
            listOf(
                ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Private),
                ListRow("b", "Board games", Progress(0, 0), Sharing.Private),
            )
        compose.setContent {
            TallyTheme(case.dark) {
                HomeScreenNoOps(
                    state = ListsUiState.Loaded(rows, partialNotice = PartialNotice(1, retrying)),
                    avatarInitial = "S",
                    onAccount = {},
                )
            }
        }
        compose.onRoot().captureGolden(case.fileName(if (retrying) "ListsPartialRetrying" else "ListsPartial"))
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0} retrying={1}")
        fun parameters(): List<Array<Any>> =
            GoldenCases.online.map { arrayOf<Any>(it, false) } + listOf(arrayOf<Any>(GoldenCases.online.first(), true))
    }
}
