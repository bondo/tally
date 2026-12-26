package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-199.3.1 LIST-06.2

private fun row(
    id: String,
    name: String,
) = ListRow(id, name, Progress(1, 2), Sharing.Private)

private val CURRENT = row("a", "Groceries")
private val AWAY = listOf(row("b", "Summer trip"), row("c", "Old vinyl"))

/** M2-199.3.1 (LIST-06.2, wireframes 03 and 53): the Archived row of the Lists screen and the Archived screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ArchivedListsTest {
    @get:Rule
    val compose = createComposeRule()

    private var opened = 0

    private fun lists(state: ListsUiState.Loaded) =
        compose.setContent {
            TallyTheme(false) { HomeScreenNoOps(state = state, onOpenArchive = { opened++ }) }
        }

    @Test
    fun theLastRowSaysHowManyAreArchivedAndOpensThem() {
        lists(ListsUiState.Loaded(listOf(CURRENT), archived = AWAY))
        compose.onNodeWithText("Groceries").assertIsDisplayed()
        compose.onNodeWithText("Summer trip").assertDoesNotExist()
        compose
            .onNodeWithText("Archived (2)")
            .assertContentDescriptionContains("Archived, 2 lists")
            .assertHasClickAction()
            .performClick()
        opened shouldBe 1
    }

    @Test
    fun theRowIsUnderTheListsAlsoWithATypeChosen() {
        lists(ListsUiState.Loaded(listOf(CURRENT), type = ListTypeFilter.PLAIN, archived = AWAY))
        val list = compose.onNodeWithText("Groceries").getUnclippedBoundsInRoot()
        compose.onNodeWithText("Archived (2)").getUnclippedBoundsInRoot().top shouldBeGreaterThan list.bottom
    }

    /** LIST-01.13 and LIST-06.2: a partial read with only archived lists says so, and keeps the row. */
    @Test
    fun aHalfReadWithOnlyArchivedListsKeepsTheRowUnderTheError() {
        lists(ListsUiState.Loaded(emptyList(), failed = true, archived = AWAY))
        compose.onNodeWithText("Try again").assertIsDisplayed()
        compose.onNodeWithText("No lists yet").assertDoesNotExist()
        compose.onNodeWithText("Archived (2)").performScrollTo().performClick()
        opened shouldBe 1
    }

    @Test
    fun underNoCollectionsTheRowStartsClearOfTheCreateListButton() {
        lists(
            ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION, allHidden = true, archived = AWAY),
        )
        val button = compose.onNodeWithText("Create list").getUnclippedBoundsInRoot()
        compose.onNodeWithText("Archived (2)").getUnclippedBoundsInRoot().bottom shouldBeLessThanOrEqualTo button.top
    }

    @Test
    fun withNothingArchivedThereIsNoRow() {
        lists(ListsUiState.Loaded(listOf(CURRENT)))
        compose.onNodeWithText("Archived", substring = true).assertDoesNotExist()
    }

    @Test
    fun withAllListsArchivedTheRowIsTheOnlyOne() {
        lists(ListsUiState.Loaded(emptyList(), archived = AWAY.take(1)))
        compose.onNodeWithText("Archived (1)").assertContentDescriptionContains("Archived, 1 list").assertIsDisplayed()
        compose.onNodeWithText("No lists yet").assertDoesNotExist()
    }

    @Test
    fun theRowStaysUnderATypeThatHidesEveryList() {
        lists(
            ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION, allHidden = true, archived = AWAY),
        )
        compose.onNodeWithText("No collections").assertIsDisplayed()
        compose.onNodeWithText("Archived (2)").performScrollTo().performClick()
        opened shouldBe 1
    }

    @Test
    fun theRowStaysUnderATypeThatHidesEveryListAlsoWithThePartialNotice() {
        lists(
            ListsUiState.Loaded(
                emptyList(),
                type = ListTypeFilter.COLLECTION,
                allHidden = true,
                partialNotice = PartialNotice(1),
                archived = AWAY,
            ),
        )
        compose.onNodeWithText("Some lists could not be loaded").assertIsDisplayed()
        compose.onNodeWithText("Archived (2)").performScrollTo().performClick()
        opened shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun theRowIsDanishToo() {
        lists(ListsUiState.Loaded(emptyList(), archived = AWAY))
        compose.onNodeWithText("Arkiveret (2)").assertContentDescriptionContains("Arkiveret, 2 lister")
    }

    @Test
    fun theArchivedScreenHasTheRowsAndBack() {
        var back = 0
        val tapped = mutableListOf<String>()
        compose.setContent {
            TallyTheme(false) {
                ArchivedListsScreen(AWAY, onBack = { back++ }, onOpenList = { tapped += it })
            }
        }
        compose.onNodeWithText("Archived").assertIsDisplayed()
        compose.onNodeWithText("Create list").assertDoesNotExist()
        compose.onNodeWithText("Old vinyl").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        tapped shouldBe listOf("c")
        back shouldBe 1
    }
}
