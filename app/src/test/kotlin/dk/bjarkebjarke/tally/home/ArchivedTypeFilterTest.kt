package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-394 LIST-06.2 LIST-07.2

private val VINYL = ListRow("c", "Old vinyl", Progress(1, 2), Sharing.Private)

/** M2-394: the filter chip on the Archived screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ArchivedTypeFilterTest {
    @get:Rule
    val compose = createComposeRule()

    private val chosen = mutableListOf<ListTypeFilter>()

    private var state by mutableStateOf(ListsUiState.Loaded(emptyList(), archived = listOf(VINYL)))

    private fun show(type: ListTypeFilter) {
        state = state.copy(type = type)
        val actions = ListsActions({}, {}, {}, { chosen += it }, {})
        // in a NavDisplay, as the route holds the order during its transition
        compose.setContent {
            TallyTheme(false) {
                NavDisplay(
                    backStack = listOf(Unit),
                    entryProvider = entryProvider { entry<Unit> { ArchivedRoute(state, actions, null, {}, {}) } },
                )
            }
        }
    }

    @Test
    fun withAFilterOnTheChipIsOnTopAndATapShowsAll() {
        show(ListTypeFilter.COLLECTION)
        val chip = compose.onNodeWithText("Collections").assertIsSelected()
        chip.fetchSemanticsNode().config[SemanticsActions.OnClick].label shouldBe "Show all"
        val row = compose.onNodeWithText("Old vinyl").getUnclippedBoundsInRoot()
        chip.getUnclippedBoundsInRoot().bottom shouldBeLessThanOrEqualTo row.top
        chip.performClick()
        chosen shouldBe listOf(ListTypeFilter.ALL)
    }

    @Test
    fun withAllTypesThereIsNoChip() {
        show(ListTypeFilter.ALL)
        compose.onNodeWithText("Old vinyl").assertIsDisplayed()
        compose.onNodeWithText("Collections").assertDoesNotExist()
        compose.onNodeWithText("All types").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun theChipIsDanishToo() {
        show(ListTypeFilter.PLAIN)
        compose.onNodeWithText("Almindelige lister").assertIsSelected()
    }
}
