package dk.bjarkebjarke.tally.connectivity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.home.ArchivedRoute
import dk.bjarkebjarke.tally.home.ListsActions
import dk.bjarkebjarke.tally.home.ListsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-412.3.1 SYNC-01.8

private const val TEXT = "Changes are waiting to be sent"

private val SAID_POLITELY = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
private val NOT_SAID = SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion)

/** M2-412.3.1 (flow.md section 6, TalkBack): the icon is a live region when it appears, once for each wait. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class WaitingSignTest {
    @get:Rule
    val compose = createComposeRule()

    private val announcement = WaitAnnouncement().apply { waitBegan() }
    private var banner by mutableStateOf(BannerState.Waiting)
    private var screen by mutableIntStateOf(0)

    private fun show() {
        compose.setContent {
            TallyTheme(false) {
                // a new key is the sign of another screen
                key(screen) { WaitingSign(banner, announcement) }
            }
        }
    }

    private fun sign() = compose.onNodeWithContentDescription(TEXT)

    private fun change(block: () -> Unit) {
        compose.runOnIdle(block)
        compose.waitForIdle()
    }

    @Test
    fun theIconIsSaidWhenItAppearsAndStaysSoWhileItShows() {
        banner = BannerState.None
        show()
        change { banner = BannerState.Waiting }
        sign().assert(SAID_POLITELY)
        sign().performClick() // composes the sign again, after the wait is marked as said
        sign().assert(SAID_POLITELY)
    }

    @Test
    fun itIsNotSaidAgainOnTheNextScreen() {
        show()
        change { screen++ }
        sign().assert(NOT_SAID)
    }

    @Test
    fun itIsNotSaidAgainAfterOfflineInBetween() {
        show()
        change { banner = BannerState.Offline }
        sign().assertDoesNotExist()
        change { banner = BannerState.Waiting }
        sign().assert(NOT_SAID)
    }

    @Test
    fun aNewWaitIsSaidAgain() {
        show()
        change {
            banner = BannerState.None
            announcement.waitEnded()
        }
        sign().assertDoesNotExist()
        change {
            announcement.waitBegan()
            banner = BannerState.Waiting
        }
        sign().assert(SAID_POLITELY)
    }

    @Test
    fun theTextOpenedByATapIsNotSaidASecondTime() {
        show()
        sign().performClick()
        compose
            .onNodeWithText(TEXT)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
            .assert(NOT_SAID)
    }

    @Test
    fun archivedListsDoesNotSayAgainWhatAnEarlierScreenSaid() {
        announcement.said()
        compose.setContent {
            TallyTheme(false) {
                val actions = ListsActions({}, {}, {}, {}, {}, waitAnnouncement = announcement)
                val lists = ListsUiState.Loaded(emptyList(), banner = BannerState.Waiting)
                // in a NavDisplay, as the route holds the order during its transition
                NavDisplay(
                    backStack = listOf(Unit),
                    entryProvider = entryProvider { entry<Unit> { ArchivedRoute(lists, actions, null, {}, {}) } },
                )
            }
        }
        sign().assert(NOT_SAID)
    }
}
