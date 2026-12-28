package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

// trace: M2-199.3.1 LIST-06.2 LIST-01.13 LIST-07.4
// trace: M2-394 LIST-06.2 LIST-07.1

private fun row(
    id: String,
    name: String,
) = ListRow(id, name, Progress(1, 2), Sharing.Private)

private val CURRENT = row("a", "Groceries")
private val AWAY = listOf(row("b", "Summer trip"), row("c", "Old vinyl"))

/** M2-199.3.1 (LIST-06.2, wireframe 03): the Archived row of the Lists screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ArchivedRowTest {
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

    // trace: M2-394 LIST-01.13
    @Test
    fun aHalfReadWithAFilterOnHasTheChipOverTheErrorAndTheRow() {
        lists(ListsUiState.Loaded(emptyList(), failed = true, type = ListTypeFilter.COLLECTION, archived = AWAY))
        compose.onNodeWithText("Collections").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsDisplayed()
    }

    @Test
    fun underNoCollectionsTheRowStartsClearOfTheCreateListButton() {
        lists(
            ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION, allHidden = true, archived = AWAY),
        )
        val button = compose.onNodeWithText("Create list").getUnclippedBoundsInRoot()
        compose.onNodeWithText("Archived (2)").getUnclippedBoundsInRoot().bottom shouldBeLessThanOrEqualTo button.top
    }

    /** R1-01: the notice's height is counted only while it shows. */
    @Test
    fun whenThePartialNoticeGoesTheRowStandsWhereItDoesWithoutOne() {
        val plain =
            ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION, allHidden = true, archived = AWAY)
        var state by mutableStateOf(plain)
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(state = state) } }

        fun top() = compose.onNodeWithText("Archived (2)").getUnclippedBoundsInRoot().top
        val never = top()
        state = plain.copy(partialNotice = PartialNotice(1))
        compose.waitForIdle()
        state = plain
        top() shouldBe never
    }

    /** The count is that of the chosen type, so the chip says which also when the row is the only one. */
    @Test
    fun withAFilterOnAndOnlyTheRowTheChipNamesTheType() {
        lists(ListsUiState.Loaded(emptyList(), type = ListTypeFilter.COLLECTION, archived = AWAY))
        compose.onNodeWithText("Collections").assertIsDisplayed()
        compose.onNodeWithText("Archived (2)").assertIsDisplayed()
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
}
