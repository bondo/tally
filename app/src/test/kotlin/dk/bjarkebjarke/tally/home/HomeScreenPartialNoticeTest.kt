package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// trace: M2-269.1.1 LIST-01.9 LIST-01.10 LIST-01.14

private const val TEXT = "Some lists could not be loaded"

/** M2-269.1.1 (wireframes 54 and 55): the notice above the lists, its button and what TalkBack is told. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w360dp-h640dp")
class HomeScreenPartialNoticeTest {
    @get:Rule
    val compose = createComposeRule()

    private var retried = 0
    private val rows = List(30) { ListRow("$it", "List $it", Progress(0, 0), Sharing.Private) }
    private var state by mutableStateOf(ListsUiState.Loaded(rows, partialNotice = PartialNotice(1)))

    private val hidden =
        ListsUiState.Loaded(
            emptyList(),
            type = ListTypeFilter.PLAIN,
            allHidden = true,
            partialNotice = PartialNotice(1),
        )

    private fun show() =
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(state = state, onRetry = { retried++ }) } }

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val notLive = SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion)

    @Test
    fun theNoticeShowsWithTheListsAndTryAgainRetries() {
        show()
        compose.onNodeWithText(TEXT).assertIsDisplayed()
        compose.onNodeWithText("List 0").assertIsDisplayed()
        compose
            .onNodeWithText("Try again")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        retried shouldBe 1
    }

    @Test
    fun theButtonIsUnavailableWhileItRetries() {
        state = state.copy(partialNotice = PartialNotice(1, retrying = true))
        show()
        compose.onNodeWithText("Try again").assertIsNotEnabled()
        state = state.copy(partialNotice = PartialNotice(2))
        compose.onNodeWithText("Try again").assertIsEnabled()
    }

    @Test
    fun noNoticeWithoutOne() {
        state = state.copy(partialNotice = null)
        show()
        compose.onNodeWithText(TEXT).assertDoesNotExist()
    }

    @Test
    fun aNoticeThatAppearsOverAListAtItsTopIsOnScreen() {
        state = state.copy(partialNotice = null)
        show()
        compose.onNodeWithText("List 0").assertIsDisplayed()
        state = state.copy(partialNotice = PartialNotice(1))
        compose.onNodeWithText(TEXT).assertIsDisplayed()
    }

    @Test
    fun itIsReadOutWhenItAppearsButNotWhenScrolledBackIntoView() {
        show()
        compose.onNodeWithText(TEXT).assert(polite)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(rows.size)
        compose.onNodeWithText(TEXT).assertDoesNotExist()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText(TEXT).assert(notLive)
        state = state.copy(partialNotice = PartialNotice(2))
        compose.onNodeWithText(TEXT).assert(polite)
    }

    @Test
    fun withNoListOfTheChosenTypeItStandsAboveThatMessage() {
        state = hidden
        show()
        val message = compose.onNodeWithText("No plain lists").fetchSemanticsNode().boundsInRoot
        compose
            .onNodeWithText(TEXT)
            .fetchSemanticsNode()
            .boundsInRoot.bottom shouldBeLessThan message.top
    }

    @Test
    @Config(qualifiers = "en-w640dp-h360dp")
    fun onALowScreenItScrollsAwayWithThatMessage() {
        RuntimeEnvironment.setFontScale(2f)
        state = hidden
        show()
        compose.onNodeWithText(TEXT).performScrollTo()
        compose.onNodeWithText("Show all").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aScreenBuiltAgainInTheSameRunIsNotToldAgain() {
        val heard = Heard()
        var on by mutableStateOf(true)
        compose.setContent { TallyTheme(false) { if (on) HomeScreenNoOps(state = state, heard = heard) } }
        compose.onNodeWithText(TEXT).assert(polite)
        on = false
        compose.waitForIdle()
        on = true
        compose.onNodeWithText(TEXT).assert(notLive)
    }

    @Test
    fun afterTheAppWasKilledANewNoticeWithAnOldNumberIsReadOut() {
        var heard = Heard()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { TallyTheme(false) { HomeScreenNoOps(state = state, heard = heard) } }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(rows.size)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText(TEXT).assert(notLive)
        heard = Heard()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(TEXT).assert(polite)
    }

    @Test
    @Config(qualifiers = "da-w360dp-h640dp")
    fun theTextsAreDanish() {
        show()
        compose.onNodeWithText("Nogle lister kunne ikke hentes").assertIsDisplayed()
        compose.onNodeWithText("Prøv igen").assertIsDisplayed()
    }
}
