package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-31.3 ITEM-05.5 ITEM-05.6 ITEM-05.7
// trace: M2-170.1 ITEM-05.6

private fun empty(
    kind: ListKind,
    sharing: Sharing = Sharing.Private,
) = OpenListUiState.Loaded("Board games", kind, Progress(0, 0), sharing, emptyList(), ItemFilter.ALL, true)

private fun allHave() =
    OpenListUiState.Loaded(
        "Board games",
        ListKind.COLLECTION,
        Progress(2, 2),
        Sharing.Private,
        emptyList(),
        ItemFilter.MISSING,
        false,
    )

/** M2-31.3 (ITEM-05.5; wireframe 13): the empty list and the nothing-missing line. */
@RunWith(RobolectricTestRunner::class)
class OpenListEmptyScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var added = 0
    private val filters = mutableListOf<ItemFilter>()

    private fun show(state: OpenListUiState) =
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(state, onAddItem = { added++ }, onFilter = { filters += it })
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyCollectionShowsTitleYearsBodyTypeAndAddItem() {
        show(empty(ListKind.COLLECTION))
        compose.onNodeWithText("This list is empty").assertIsDisplayed()
        compose.onNodeWithText("Add the first item. You can add years now or later.").assertIsDisplayed()
        compose.onNodeWithText("No items yet").assertIsDisplayed()
        compose.onNodeWithText("Private").assertIsDisplayed()
        compose.onNodeWithText("Collection").assertIsDisplayed()
        compose.onNodeWithText("Add item").performClick()
        added shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyPlainListMentionsNoYearsAndSaysPlainList() {
        show(empty(ListKind.PLAIN, Sharing.Shared("Anna")))
        compose.onNodeWithText("Add the first item.").assertIsDisplayed()
        compose.onNodeWithText("No items yet").assertIsDisplayed()
        compose.onNodeWithText("Shared by Anna").assertIsDisplayed()
        compose.onNodeWithText("Plain list").assertIsDisplayed()
        compose.onNodeWithText("Collection").assertDoesNotExist()
        compose.onNodeWithText("Add the first item. You can add years now or later.").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun theEmptyStateIsDanish() {
        show(empty(ListKind.COLLECTION))
        compose.onNodeWithText("Listen er tom").assertIsDisplayed()
        compose
            .onNodeWithText("Tilføj den første ting. Årstal kan du tilføje nu eller senere.")
            .assertIsDisplayed()
        compose.onNodeWithText("Ingen ting endnu").assertIsDisplayed()
        compose.onNodeWithText("Samling").assertIsDisplayed()
        compose.onNodeWithText("Tilføj ting").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theEmptyStateHasNoFilterChip() {
        show(empty(ListKind.COLLECTION))
        compose.onNodeWithText("Missing").assertDoesNotExist()
        compose.onNodeWithText("Have").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun whenTheFilterHidesEveryItemYouHaveThemAllAndTheChipTurnsItOff() {
        show(allHave())
        compose.onNodeWithText("You have them all").assertIsDisplayed()
        compose.onNodeWithText("This list is empty").assertDoesNotExist()
        compose.onNodeWithText("Missing").performClick()
        filters shouldBe listOf(ItemFilter.ALL)
    }

    // trace: M2-170.1 ITEM-05.6
    @Test
    @Config(qualifiers = "en")
    fun whenTheHaveFilterHidesEveryItemItSaysYouHaveNoneAndTheChipTurnsItOff() {
        show(allHave().copy(progress = Progress(0, 2), filter = ItemFilter.HAVE))
        compose.onNodeWithText("You don't have any of these yet").assertIsDisplayed()
        compose.onNodeWithText("You have them all").assertDoesNotExist()
        compose.onNodeWithText("Have").performClick()
        filters shouldBe listOf(ItemFilter.ALL)
    }

    @Test
    @Config(qualifiers = "da")
    fun youHaveNoneIsDanish() {
        show(allHave().copy(progress = Progress(0, 2), filter = ItemFilter.HAVE))
        compose.onNodeWithText("Du har ingen af dem endnu").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyListWithTheFilterOnStillShowsTheEmptyStateNotYouHaveThemAll() {
        show(empty(ListKind.COLLECTION).copy(filter = ItemFilter.MISSING))
        compose.onNodeWithText("This list is empty").assertIsDisplayed()
        compose.onNodeWithText("You have them all").assertDoesNotExist()
        compose.onNodeWithText("Add item").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun anEmptyListWithTheFilterOnStillShowsTheEmptyStateInDanish() {
        show(empty(ListKind.PLAIN).copy(filter = ItemFilter.MISSING))
        compose.onNodeWithText("Listen er tom").assertIsDisplayed()
        compose.onNodeWithText("Du har dem alle").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun youHaveThemAllIsDanish() {
        show(allHave())
        compose.onNodeWithText("Du har dem alle").assertIsDisplayed()
    }
}
