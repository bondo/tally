package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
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

// trace: M2-199.3.2 LIST-06.2 SYNC-01.4
// trace: M2-394 LIST-06.2 LIST-07.1

private val AWAY =
    listOf(
        ListRow("b", "Summer holiday", Progress(12, 30), Sharing.Shared("Anna")),
        ListRow("c", "Old vinyl", Progress(2, 11), Sharing.Private),
    )

/** M2-199.3.2 goldens: the Archived screen (wireframe 53), and M2-394's, with the chip of a type filter. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchivedListsScreenshotTest(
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
    fun theArchivedScreen() =
        capture("ArchivedLists") {
            val banner = if (case.offline) BannerState.Offline else BannerState.None
            ArchivedListsScreen(AWAY, {}, {}, {}, banner = banner)
        }

    @Test
    fun theArchivedScreenWithAFilterOn() =
        capture("ArchivedListsFiltered") {
            val banner = if (case.offline) BannerState.Offline else BannerState.None
            ArchivedListsScreen(AWAY, {}, {}, {}, banner = banner, type = ListTypeFilter.COLLECTION)
        }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun parameters(): List<Array<Any>> = GoldenCases.withOffline.map { arrayOf(it) }
    }
}
