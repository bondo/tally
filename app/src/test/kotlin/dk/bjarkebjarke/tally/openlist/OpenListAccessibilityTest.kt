package dk.bjarkebjarke.tally.openlist

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

private val ROWS =
    (1..20).map { ListItem("$it", "Ting $it", false, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u") }

private fun state(
    rows: List<ListItem> = ROWS,
    filter: ItemFilter = ItemFilter.ALL,
    readOnly: Boolean = false,
) = OpenListUiState.Loaded(
    "Indkøb",
    ListKind.PLAIN,
    Progress(0, ROWS.size),
    Sharing.Private,
    rows,
    filter = filter,
    empty = false,
    mine = true,
    readOnly = readOnly,
)

// trace: M2-313.1 ITEM-05.6 LIST-01.8

/** M2-313.1 (issue #1207, A-09 and A-10): what TalkBack is told, and the room a read-only list has for its items. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenListAccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        state: OpenListUiState,
        banner: BannerState = BannerState.None,
    ) = compose.setContent { TallyTheme(false) { OpenListScreenNoOps(state, banner = banner) } }

    private fun announced(text: String) =
        compose
            .onNodeWithText(text)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

    @Test
    @Config(qualifiers = "da")
    fun nothingMissingIsReadOut() {
        show(state(emptyList(), ItemFilter.MISSING))
        announced("Du har dem alle")
    }

    @Test
    @Config(qualifiers = "en")
    fun nothingHadIsReadOut() {
        show(state(emptyList(), ItemFilter.HAVE))
        announced("You don't have any of these yet")
    }

    @Test
    @Config(qualifiers = "da-w640dp-h360dp-land-xhdpi", fontScale = 2.0f)
    fun aReadOnlyListSidewaysAtLargeTextGivesItsItemsRoom() = roomForItems()

    @Test
    @Config(qualifiers = "da-w320dp-h568dp-xhdpi", fontScale = 2.0f)
    fun aReadOnlyListOnASmallPhoneAtLargeTextGivesItsItemsRoom() = roomForItems()

    /** The update prompt scrolls away with the items; the summary and the chips stay. */
    private fun roomForItems() {
        show(state(readOnly = true), BannerState.Offline)
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToNode(hasText("Ting 20"))
        compose.onNodeWithText("Opdater appen for at redigere denne liste").assertIsNotDisplayed()
        val chips = compose.onNodeWithText("Mangler").assertIsDisplayed().getBoundsInRoot()
        val list = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).getBoundsInRoot()
        val room = list.bottom - chips.bottom
        assert(room >= MIN_ROOM) { "room for the items: $room" }
    }

    @Test
    @Config(qualifiers = "da")
    fun aReadOnlyListShowsThePromptBeforeAnyScroll() {
        show(state(readOnly = true))
        compose.onNodeWithText("Opdater appen for at redigere denne liste").assertIsDisplayed()
        compose.onNodeWithText("Ting 1").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun aReadOnlyListWithEveryItemFilteredAwayStillShowsThePrompt() {
        show(state(emptyList(), ItemFilter.MISSING, readOnly = true))
        compose.onNodeWithText("Opdater appen for at redigere denne liste").assertIsDisplayed()
        announced("Du har dem alle")
    }

    @Test
    @Config(qualifiers = "da-w640dp-h360dp-land-xhdpi", fontScale = 2.0f)
    fun theFilteredEmptyMessageOfAReadOnlyListCanBeScrolledTo() {
        show(state(emptyList(), ItemFilter.MISSING, readOnly = true), BannerState.Offline)
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToNode(hasText("Du har dem alle"))
        announced("Du har dem alle")
        compose.onNodeWithText("Mangler").assertIsDisplayed()
    }

    // no scroll by hand: a message below the fold is not there for TalkBack to read out
    @Test
    @Config(qualifiers = "da-w640dp-h360dp-land-xhdpi", fontScale = 2.0f)
    fun choosingAFilterThatEmptiesAReadOnlyListShowsTheMessage() {
        var shown by mutableStateOf(state(readOnly = true))
        compose.setContent {
            TallyTheme(false) { OpenListScreenNoOps(shown, banner = BannerState.Offline) }
        }
        shown = state(emptyList(), ItemFilter.MISSING, readOnly = true)
        announced("Du har dem alle")
        compose.onNodeWithText("Mangler").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun aListThatTurnsReadOnlyWhileOpenShowsThePrompt() {
        var shown by mutableStateOf(state())
        compose.setContent { TallyTheme(false) { OpenListScreenNoOps(shown) } }
        compose.onNodeWithText("Ting 1").assertIsDisplayed()
        shown = state(readOnly = true)
        compose.onNodeWithText("Opdater appen for at redigere denne liste").assertIsDisplayed()
        compose.onNodeWithText("Ting 1").assertIsDisplayed()
    }

    // only a list that turns read-only goes to the top
    @Test
    @Config(qualifiers = "da")
    fun aReadOnlyListKeepsItsPlaceOverARestore() {
        val restore = StateRestorationTester(compose)
        restore.setContent { TallyTheme(false) { OpenListScreenNoOps(state(readOnly = true)) } }
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToNode(hasText("Ting 20"))
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Ting 20").assertIsDisplayed()
        compose.onNodeWithText("Opdater appen for at redigere denne liste").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun aWritableListHasNoPrompt() {
        show(state())
        compose.onNodeWithText("Opdater appen for at redigere denne liste").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun aListNotOnThisPhoneIsReadOut() {
        show(OpenListUiState.NotOnPhone, BannerState.Offline)
        announced(ApplicationProvider.getApplicationContext<Context>().getString(R.string.open_list_not_on_phone))
    }

    private companion object {
        // a row is about 96 dp at 200 % text (issue #1207)
        val MIN_ROOM = 96.dp
    }
}
