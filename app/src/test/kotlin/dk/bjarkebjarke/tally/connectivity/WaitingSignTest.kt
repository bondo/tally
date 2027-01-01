package dk.bjarkebjarke.tally.connectivity

import android.os.SystemClock
import android.view.MotionEvent
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.test.espresso.Espresso
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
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
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-412.3 SYNC-01.8 SYNC-01.9

private const val WAITING = "Changes are waiting to be sent"

/** M2-412.3 (M2-O11, wireframes 115 to 118): online with a change that waits, a sign in the top bar and no bar. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w360dp-h640dp")
class WaitingSignTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var banner by mutableStateOf(BannerState.None)

    private fun show(screen: @Composable () -> Unit) {
        compose.setContent { TallyTheme(false) { screen() } }
        compose.waitForIdle()
    }

    private val rows = listOf(ListRow("a", "Camping", Progress(1, 2), Sharing.Private))

    private val items =
        listOf(ListItem("1", "Tent", false, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u"))

    private val open =
        OpenListUiState.Loaded("Shop", ListKind.PLAIN, Progress(0, 1), Sharing.Private, items, ItemFilter.ALL, false)

    private fun lists() = show { HomeScreenNoOps(state = ListsUiState.Loaded(rows, banner = banner)) }

    private fun archived() = show { ArchivedListsScreen(rows, {}, {}, {}, banner = banner) }

    private fun openList(state: OpenListUiState = open) =
        show { OpenListScreenNoOps(state, banner = banner, listName = "Shop") }

    private fun becomes(state: BannerState) {
        banner = state
        compose.waitForIdle()
    }

    private fun sign() = compose.onNodeWithContentDescription(WAITING)

    private fun tip() = compose.onNodeWithText(WAITING)

    private fun signWhileOnlineOnly() {
        sign().assertDoesNotExist()
        becomes(BannerState.Waiting)
        sign().assertHasClickAction().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
        tip().assertDoesNotExist()
        becomes(BannerState.Offline)
        sign().assertDoesNotExist()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertExists()
    }

    private fun stays(bounds: () -> DpRect) {
        val before = bounds()
        becomes(BannerState.Waiting)
        bounds() shouldBe before
        becomes(BannerState.None)
        bounds() shouldBe before
    }

    private fun row(name: String) = compose.onNode(hasText(name, substring = true)).getBoundsInRoot()

    @Test
    fun `Lists has the sign and no bar while online, and no row moves`() {
        lists()
        stays { row("Camping") }
        signWhileOnlineOnly()
    }

    @Test
    fun `Archived lists has the sign and no bar while online, and no row moves`() {
        archived()
        stays { row("Camping") }
        signWhileOnlineOnly()
    }

    @Test
    fun `the open list has the sign and no bar while online, and no row moves`() {
        openList()
        stays { row("Tent") }
        signWhileOnlineOnly()
    }

    @Test
    fun `a list not read yet has the sign`() {
        openList(OpenListUiState.NotOnPhone)
        signWhileOnlineOnly()
    }

    private fun tapped() {
        becomes(BannerState.Waiting)
        sign().performClick()
        compose.waitForIdle()
    }

    @Test
    fun `a tap shows the text, and no timer takes it away`() {
        openList()
        tapped()
        tip().assertExists()
        compose.mainClock.advanceTimeBy(60_000)
        tip().assertExists()
    }

    @Test
    fun `Back closes the text`() {
        openList()
        tapped()
        Espresso.pressBack()
        compose.waitForIdle()
        tip().assertDoesNotExist()
        sign().assertExists()
    }

    @Test
    fun `a tap elsewhere closes the text`() {
        openList()
        tapped()
        compose.runOnUiThread {
            val now = SystemClock.uptimeMillis()
            val outside = MotionEvent.obtain(now, now, MotionEvent.ACTION_OUTSIDE, 0f, 0f, 0)
            WindowInspector.getGlobalWindowViews().last().dispatchTouchEvent(outside)
            outside.recycle()
        }
        compose.waitForIdle()
        tip().assertDoesNotExist()
    }

    @Test
    fun `the text goes with the sign and does not come back with the next one`() {
        openList()
        tapped()
        becomes(BannerState.None)
        tip().assertDoesNotExist()
        becomes(BannerState.Waiting)
        tip().assertDoesNotExist()
    }
}
