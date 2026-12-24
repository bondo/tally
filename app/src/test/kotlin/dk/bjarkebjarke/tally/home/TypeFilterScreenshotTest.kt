package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M2-198.2 LIST-07.1 LIST-07.4

/** M2-198.2 goldens with a filter on: the chip over a row, and no list of the type, in [GoldenCases.online]. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TypeFilterScreenshotTest(
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun chipOverTheRows() =
        capture("ListsFiltered", listOf(ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna"))))

    @Test
    fun noListOfTheType() = capture("ListsNoneOfType", emptyList())

    private fun capture(
        screen: String,
        rows: List<ListRow>,
    ) {
        val state = ListsUiState.Loaded(rows, type = ListTypeFilter.COLLECTION, allHidden = rows.isEmpty())
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent {
            TallyTheme(case.dark) {
                HomeScreenNoOps(state = state, avatarInitial = "S", onAccount = {})
            }
        }
        compose.onRoot().captureGolden(case.fileName(screen))
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun parameters(): List<Array<Any>> = GoldenCases.online.map { arrayOf(it) }
    }
}
