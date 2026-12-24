package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListSort
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-96.2 LIST-01.6

/** M2-96 (LIST-01.6): the sort menu in the Lists top bar, in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class HomeScreenSortTest {
    @get:Rule
    val compose = createComposeRule()

    private val chosen = mutableListOf<ListSort>()

    private fun show(sort: ListSort = ListSort.LAST_OPENED) =
        compose.setContent {
            TallyTheme(false) {
                HomeScreenNoOps(
                    state = ListsUiState.Loaded(emptyList(), sort = sort),
                    onSort = { chosen += it },
                )
            }
        }

    private fun menuIsOffered(
        sortLabel: String,
        lastOpened: String,
        name: String,
    ) {
        compose.onNodeWithContentDescription(sortLabel).performClick()
        compose.onNodeWithText(lastOpened).assertIsDisplayed()
        compose.onNodeWithText(name).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theTopBarOffersLastOpenedAndNameInEnglish() {
        show()
        menuIsOffered("Sort and filter", "Last opened", "Name")
    }

    @Test
    @Config(qualifiers = "da")
    fun theTopBarOffersLastOpenedAndNameInDanish() {
        show()
        menuIsOffered("Sortér og filtrer", "Sidst åbnet", "Navn")
    }

    @Test
    @Config(qualifiers = "en")
    fun theCurrentChoiceIsMarkedAndAChoiceIsReported() {
        show(ListSort.NAME)
        compose.onNodeWithContentDescription("Sort and filter").performClick()
        compose.onNodeWithText("Name").assertIsSelected()
        compose.onNodeWithText("Last opened").assertIsNotSelected()
        compose.onNodeWithText("Last opened").performClick()
        chosen shouldBe listOf(ListSort.LAST_OPENED)
    }

    @Test
    @Config(qualifiers = "en")
    fun theMenuClosesAfterAChoice() {
        show()
        compose.onNodeWithContentDescription("Sort and filter").performClick()
        compose.onNodeWithText("Name").performClick()
        compose.onNodeWithText("Last opened").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun withLastOpenedChosenOnlyLastOpenedIsMarked() {
        show(ListSort.LAST_OPENED)
        compose.onNodeWithContentDescription("Sort and filter").performClick()
        compose.onNodeWithText("Last opened").assertIsSelected()
        compose.onNodeWithText("Name").assertIsNotSelected()
    }
}
