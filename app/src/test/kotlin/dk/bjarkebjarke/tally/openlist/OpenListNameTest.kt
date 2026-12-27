package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-384 ITEM-05.10

/** The open list's top bar has the name the Lists screen has until the list itself is read. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListNameTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")

    private var silent = false

    /** The lists whose items are still on their way. */
    private val onTheirWay = MutableStateFlow(setOf("l1", "l2"))
    private val slow =
        object : Items by items {
            override fun open(listId: String) =
                if (silent) {
                    emptyFlow()
                } else {
                    onTheirWay.flatMapLatest { if (listId in it) flowOf(OpenList.Loading) else items.open(listId) }
                }
        }
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val work = OpenListWork(archive = FakeArchivedLists())
    private val model = OpenListViewModel(slow, FakeLastOpenedStore(), me, FakeHouseholdDetails(), work) { 9_000L }
    private val sheet = ItemSheetViewModel(slow, { 9_000L }, SavedStateHandle())

    private var backs = 0
    private var id by mutableStateOf("l1")
    private var listName by mutableStateOf<String?>("Groceries")
    private var banner by mutableStateOf(BannerState.None)

    private fun show() {
        items.seed(TallyList("l1", ListKind.PLAIN, "Groceries", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0))
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, id, sheet, onBack = { backs++ }, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> }, banner = banner, listName = listName)
            }
        }
        compose.waitForIdle()
    }

    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun read(listId: String) {
        onTheirWay.value -= listId
        compose.waitForIdle()
    }

    @Test
    fun theNameShowsBeforeTheFirstReadAndNothingElseOfTheList() {
        show()
        compose.onNodeWithText("Groceries").assertIsDisplayed().assert(heading)
        compose.onNodeWithContentDescription("List menu").assertDoesNotExist()
        compose.onNodeWithText("Add item").assertDoesNotExist()
        compose.onNodeWithText("No items yet").assertDoesNotExist()
        compose.onNodeWithText("This list is empty").assertDoesNotExist()
    }

    @Test
    fun theNameShowsAlsoWhileNothingAtAllIsRead() {
        silent = true
        show()
        compose.onNodeWithText("Groceries").assertIsDisplayed().assert(heading)
    }

    @Test
    fun aRenameThatComesWithTheReadShowsTheNewName() {
        listName = "Old name"
        show()
        compose.onNodeWithText("Old name").assertIsDisplayed()
        read("l1")
        compose.onNodeWithText("Groceries").assertIsDisplayed()
        compose.onNodeWithText("Old name").assertDoesNotExist()
    }

    @Test
    fun anotherListOpenedNextNeverShowsTheFirstOnesName() {
        onTheirWay.value = setOf("l2")
        show()
        compose.onNodeWithContentDescription("List menu").assertExists()
        id = "l2"
        listName = null
        compose.waitForIdle()
        compose.onNodeWithText("Groceries").assertDoesNotExist()
        listName = "Films"
        compose.waitForIdle()
        compose.onNode(hasText("Films") and heading).assertIsDisplayed()
        compose.onNodeWithText("Groceries").assertDoesNotExist()
    }

    @Test
    fun offlineTheNameShowsAboveWhyTheListIsNotThere() {
        banner = BannerState.Offline
        show()
        compose.onNodeWithText("Groceries").assertIsDisplayed()
        compose.onNodeWithText("are not on this phone yet", substring = true).assertIsDisplayed()
    }

    @Test
    fun aListThatIsGoneIsStillLeft() {
        onTheirWay.value = emptySet()
        id = "gone"
        show()
        compose.waitForIdle()
        check(backs == 1) { "left $backs times" }
        compose.onNodeWithText("Groceries").assertDoesNotExist()
    }

    @Test
    fun anArchivedListOnItsWayOutDoesNotShowTheNameTheListsScreenHadBefore() {
        listName = "Old name"
        show()
        read("l1")
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Archive list").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Old name").assertDoesNotExist()
    }
}
