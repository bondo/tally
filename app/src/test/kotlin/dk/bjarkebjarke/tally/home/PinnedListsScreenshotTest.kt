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

// trace: M2-197.3 LIST-05.1

private val ROWS =
    listOf(
        ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna"), pinned = true),
        ListRow("b", "Groceries", Progress(2, 11), Sharing.Shared(null)),
    )

/** M2-197.3 goldens of a pinned row over an unpinned one (wireframe 03), in [GoldenCases.online]. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PinnedListsScreenshotTest(
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aPinnedRowOverAnUnpinnedOne() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent {
            TallyTheme(case.dark) {
                HomeScreenNoOps(state = ListsUiState.Loaded(ROWS), avatarInitial = "S", onAccount = {})
            }
        }
        compose.onRoot().captureGolden(case.fileName("ListsPinned"))
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun parameters(): List<Array<Any>> = GoldenCases.online.map { arrayOf(it) }
    }
}
