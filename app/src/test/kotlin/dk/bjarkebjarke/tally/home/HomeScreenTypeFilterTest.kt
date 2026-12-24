package dk.bjarkebjarke.tally.home

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-198.2 LIST-07.1 LIST-07.2 LIST-07.4

/** M2-198.2 (LIST-07, M2.md 8.5): the type filter's menu group, chip and empty result, in English and Danish. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class HomeScreenTypeFilterTest {
    @get:Rule
    val compose = createComposeRule()

    private val chosen = mutableListOf<ListTypeFilter>()

    private val rows = listOf(ListRow("a", "Vinyl", Progress(1, 2), Sharing.Private))

    private fun show(state: ListsUiState.Loaded) =
        compose.setContent {
            TallyTheme(false) { HomeScreenNoOps(state = state, onShowType = { chosen += it }) }
        }

    private fun openMenu(label: String = "Sort and filter") = compose.onNodeWithContentDescription(label).performClick()

    @Test
    fun theMenuHasTheShowGroupWithTheCurrentTypeSelected() {
        show(ListsUiState.Loaded(emptyList()))
        openMenu()
        compose.onNodeWithText("Show").assertIsDisplayed()
        compose.onNodeWithText("All types").assertIsSelected()
        compose.onNodeWithText("Plain lists").assertIsNotSelected()
        compose.onNodeWithText("Collections").assertIsNotSelected()
        // The order keeps its own mark.
        compose.onNodeWithText("Last opened").assertIsSelected()
    }

    @Test
    fun aChosenTypeIsMarkedAndAChoiceIsReportedAndTheMenuCloses() {
        show(ListsUiState.Loaded(emptyList(), type = ListTypeFilter.PLAIN))
        openMenu()
        compose.onNodeWithText("All types").assertIsNotSelected()
        compose.onNodeWithText("Collections").performClick()
        chosen shouldBe listOf(ListTypeFilter.COLLECTION)
        compose.onNodeWithText("Show").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun theMenuIsDanish() {
        show(ListsUiState.Loaded(emptyList()))
        openMenu("Sortér og filtrer")
        listOf("Vis", "Alle typer", "Almindelige lister", "Samlinger").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
    }

    @Test
    fun withAFilterOnAChipNamesTheTypeAndATapShowsAll() {
        show(ListsUiState.Loaded(rows, type = ListTypeFilter.COLLECTION))
        val chip = compose.onNodeWithText("Collections")
        chip.assertIsDisplayed().assertIsSelected()
        chip.fetchSemanticsNode().config[SemanticsActions.OnClick].label shouldBe "Show all"
        compose.onNodeWithText("Vinyl").assertIsDisplayed()
        chip.performClick()
        chosen shouldBe listOf(ListTypeFilter.ALL)
    }

    @Test
    @Config(qualifiers = "da")
    fun theChipIsDanish() {
        show(ListsUiState.Loaded(rows, type = ListTypeFilter.PLAIN))
        val chip = compose.onNodeWithText("Almindelige lister")
        chip.fetchSemanticsNode().config[SemanticsActions.OnClick].label shouldBe "Vis alle"
    }

    @Test
    fun withAllTypesThereIsNoChip() {
        show(ListsUiState.Loaded(rows))
        compose.onNodeWithText("Collections").assertDoesNotExist()
        compose.onNodeWithText("Plain lists").assertDoesNotExist()
    }

    @Test
    fun noCollectionsSaysSoAndOffersShowAll() {
        show(ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION, allHidden = true))
        compose.onNodeWithText("No collections").assertIsDisplayed()
        compose.onNodeWithText("Collections").assertIsDisplayed()
        compose.onNodeWithText("No lists yet").assertDoesNotExist()
        compose.onNodeWithText("Show all").performClick()
        chosen shouldBe listOf(ListTypeFilter.ALL)
    }

    @Test
    fun noPlainListsSaysSo() {
        show(ListsUiState.Loaded(emptyList(), type = ListTypeFilter.PLAIN, allHidden = true))
        compose.onNodeWithText("No plain lists").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theEmptyResultIsDanish() {
        show(ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION, allHidden = true))
        compose.onNodeWithText("Ingen samlinger").assertIsDisplayed()
        compose.onNodeWithText("Vis alle").assertIsDisplayed()
    }

    @Test
    fun withNoListsAtAllTheFirstUseTextShowsWithoutTheChip() {
        show(ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION))
        compose.onNodeWithText("No lists yet").assertIsDisplayed()
        compose.onNodeWithText("Collections").assertDoesNotExist()
        compose.onNodeWithText("Show all").assertDoesNotExist()
    }

    @Test
    fun aFailedReadShowsItsErrorWithoutTheChip() {
        show(ListsUiState.Loaded(emptyList(), failed = true, type = ListTypeFilter.COLLECTION))
        compose.onNodeWithText("Try again").assertIsDisplayed()
        compose.onNodeWithText("Collections").assertDoesNotExist()
    }
}
