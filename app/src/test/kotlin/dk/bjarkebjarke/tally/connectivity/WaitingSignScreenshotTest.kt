package dk.bjarkebjarke.tally.connectivity

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.ScreenshotOptions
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

private const val LONG_NAME = "Julepynt og mobiler fra loftet"

private val ROWS = listOf(ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna")))

private val ITEMS =
    listOf(ListItem("1", "Bell", true, 1984, null, "u", Instant.EPOCH, Instant.EPOCH, "u"))

private val OPEN =
    OpenListUiState.Loaded(
        "Christmas mobiles",
        ListKind.COLLECTION,
        Progress(1, 1),
        Sharing.Shared("Anna"),
        ITEMS,
        ItemFilter.ALL,
        false,
    )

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
        show(content)
        compose.onRoot().captureGolden(case.fileName(name))
    }

    private fun show(content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { content() } }
    }

    @Test
    fun lists() =
        capture("ListsScreenWaiting") {
            val state = ListsUiState.Loaded(ROWS, banner = BannerState.Waiting)
            HomeScreenNoOps(state = state, avatarInitial = "B", onAccount = {})
        }

    @Test
    fun archived() =
        capture("ArchivedListsWaiting") { ArchivedListsScreen(ROWS, {}, {}, {}, banner = BannerState.Waiting) }

    @Test
    fun openList() = capture("OpenListWaiting") { OpenListScreenNoOps(OPEN, banner = BannerState.Waiting) }

    // R1-04 of the review of #1969 (wireframes 116 and 122): the text a tap shows, beside a long list name. The text
    // is in a window of its own, so the whole screen is captured, as in MoveHandleScreenshotTest.
    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun openedText() {
        show { OpenListScreenNoOps(OPEN.copy(name = LONG_NAME), banner = BannerState.Waiting) }
        // A semantics click leaves no ripple on the button, which would be caught halfway.
        compose.onNode(hasClickAction() and hasContentDescription(text())).performSemanticsAction(
            SemanticsActions.OnClick,
        )
        compose.waitForIdle()
        captureScreenRoboImage(
            "src/test/screenshots/${case.fileName("OpenListWaitingText")}",
            roborazziOptions = ScreenshotOptions.exact,
        )
    }

    private fun text() =
        if (case.language == "da") "Ændringer venter på at blive sendt" else "Changes are waiting to be sent"

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun parameters(): List<Array<Any>> = GoldenCases.online.map { arrayOf(it) }
    }
}
