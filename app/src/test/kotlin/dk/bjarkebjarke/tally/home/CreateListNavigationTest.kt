package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.openlist.OpenListAsks
import dk.bjarkebjarke.tally.openlist.OpenListRoute
import dk.bjarkebjarke.tally.openlist.OpenListViewModel
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.start.noneLost
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.shown
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** M2-30.4 (LIST-02): Create list opens the dialog; a created list opens on the open list's empty state (M2-31). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
@OptIn(ExperimentalCoroutinesApi::class)
class CreateListNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val lists = FakeLists("sam")
    private val model = CreateListViewModel(lists, SavedStateHandle(), FakeSessionState())
    private val items = FakeItems("sam")
    private val openModel =
        OpenListViewModel(
            items,
            FakeLastOpenedStore(),
            FakeCurrentMembership().apply { user = CurrentUser("sam", null) },
            FakeHouseholdDetails(),
            OpenListAsks(UpdateRechecks(), FakePinnedLists(), FakeArchivedLists(), noneLost(), FakeItemOrders()),
            AppDispatchers(default = UnconfinedTestDispatcher()),
        )

    private fun stored() = runBlocking { lists.shown() }

    private fun show() =
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                onCreateList = model::open,
                createList = { onCreated -> CreateListRoute(model) { onCreated(it.id) } },
                openList = {
                    id,
                    onBack,
                    _,
                    ->
                    OpenListRoute(
                        openModel,
                        id,
                        ItemSheetViewModel(items, SavedStateHandle()),
                        onBack,
                        {},
                        { _, _ -> },
                        { _, _ -> },
                    )
                },
            )
        }

    @Test
    fun createListOpensTheDialog() {
        show()
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("New list").assertExists()
    }

    /** FakeLists and FakeItems are separate stores: the list the fake Lists will create is put where items are read. */
    private fun create(name: String): String {
        val now = Instant.EPOCH
        items.seed(TallyList("list1", ListKind.PLAIN, name, "sam", null, now, now, 0, 0))
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("List name").performTextInput(name)
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        return stored().single().id.also { it shouldBe "list1" }
    }

    @Test
    fun aCreatedListOpensOnTheEmptyStateAndBackReturnsToTheLists() {
        show()
        create("Movies")
        compose.onNodeWithText("This list is empty").assertExists()
        compose.onNodeWithText("Add item").assertExists()
        compose.onNodeWithText("New list").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Create list").assertExists()
        compose.onNodeWithText("This list is empty").assertDoesNotExist()
    }

    /** System Back (gesture or button) must reach the Lists from the open list. */
    @Test
    fun systemBackFromTheOpenedListReturnsToTheLists() {
        show()
        create("Movies")
        compose.onNodeWithText("This list is empty").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Create list").assertExists()
        compose.onNodeWithText("This list is empty").assertDoesNotExist()
    }

    @Test
    fun aListThatIsGoneWhileOpenReturnsToTheLists() {
        show()
        create("Movies")
        items.seed(TallyList("list1", ListKind.PLAIN, "Movies", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0, true))
        compose.waitForIdle()
        compose.onNodeWithText("Create list").assertExists()
        compose.onNodeWithText("This list is empty").assertDoesNotExist()
    }

    @Test
    fun anEmptyNameKeepsTheDialogAndOpensNothing() {
        show()
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("Create").performClick()
        compose.onNodeWithText("Enter a name").assertExists()
        stored() shouldBe emptyList()
    }
}
