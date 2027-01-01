package dk.bjarkebjarke.tally.connectivity

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.home.ArchivedListsScreen
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.openlist.OpenListUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-412.3 SYNC-01.8

private val ROWS = listOf(ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna")))

private val ITEMS =
    listOf(ListItem("1", "Bell", true, 1984, null, "u", Instant.EPOCH, Instant.EPOCH, "u"))

/** M2-412.3 goldens (wireframes 115, 117, 118, 122 and 124): the sign in the top bar of the three screens. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaitingSignScreenshotTest(
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { content() } }
        compose.onRoot().captureGolden(case.fileName(name))
    }

    @Test
    fun lists() =
        capture("ListsScreenWaiting") {
            val state = ListsUiState.Loaded(ROWS, banner = BannerState.Waiting)
            HomeScreenNoOps(state = state, avatarInitial = "B", onAccount = {})
        }

    @Test
    fun archived() =
        capture("ArchivedListsWaiting") {
            ArchivedListsScreen(ROWS, {}, {}, {}, banner = BannerState.Waiting)
        }

    @Test
    fun openList() =
        capture("OpenListWaiting") {
            val state =
                OpenListUiState.Loaded(
                    "Christmas mobiles",
                    ListKind.COLLECTION,
                    Progress(1, 1),
                    Sharing.Shared("Anna"),
                    ITEMS,
                    ItemFilter.ALL,
                    false,
                )
            OpenListScreenNoOps(state, banner = BannerState.Waiting)
        }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun parameters(): List<Array<Any>> = GoldenCases.online.map { arrayOf(it) }
    }
}
