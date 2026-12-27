package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.shown
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-30.3 LIST-04.1 LIST-04.2

/** M2-30.3 (LIST-04; wireframes 10 and 11): the menu's Delete entry and the confirmation, English and Danish. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DeleteListDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private var confirms = 0
    private var cancels = 0
    private val asked = mutableListOf<Pair<String, Int>>()

    private fun dialog(ask: DeleteAsk) =
        compose.setContent { TallyTheme(false) { DeleteListDialog(ask, { confirms++ }, { cancels++ }) } }

    private fun screen() =
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(
                    OpenListUiState.Loaded(
                        "Board games",
                        ListKind.PLAIN,
                        Progress(2, 30),
                        Sharing.Private,
                        emptyList(),
                        filter = ItemFilter.ALL,
                        empty = false,
                    ),
                    onDelete = { name, count -> asked += name to count },
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun theMenuOffersDeleteAndAsksWithTheNameAndItemCount() {
        screen()
        compose.onNodeWithText("Delete list").assertDoesNotExist()
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Delete list").performClick()
        asked shouldBe listOf("Board games" to 30)
    }

    @Test
    @Config(qualifiers = "da")
    fun theMenuIsInDanish() {
        screen()
        compose.onNodeWithContentDescription("Listemenu").performClick()
        compose.onNodeWithText("Slet liste").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theConfirmationNamesTheListAndItsItems() {
        dialog(DeleteAsk("Christmas mobiles", 30))
        compose.onNodeWithText("Delete list?").assertIsDisplayed()
        compose
            .onNodeWithText("“Christmas mobiles” and its 30 items will be deleted for everyone", substring = true)
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun oneItemIsSingular() {
        dialog(DeleteAsk("Mobiles", 1))
        compose.onNodeWithText("“Mobiles” and its 1 item will be deleted", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theConfirmationIsInDanish() {
        dialog(DeleteAsk("Julemobiler", 30))
        compose.onNodeWithText("Slet liste?").assertIsDisplayed()
        compose.onNodeWithText("»Julemobiler« og dens 30 ting slettes", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun deleteConfirmsAndCancelOnlyCancels() {
        dialog(DeleteAsk("Games", 3))
        compose.onNodeWithText("Cancel").performClick()
        cancels shouldBe 1
        confirms shouldBe 0
        compose.onNodeWithText("Delete").performClick()
        confirms shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun anAskForAnotherListShowsNoDialog() {
        val model =
            DeleteListViewModel(
                FakeLists("sam"),
                FakeConnectivity(),
                TestScope(UnconfinedTestDispatcher()),
            ).apply { open("l1", "Games", 2) }
        compose.setContent { TallyTheme(false) { DeleteListRoute(model, "l2", SnackbarHostState(), {}) {} } }
        compose.onNodeWithText("Delete list?").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun confirmingDeletesTheListAndLeavesIt() {
        val lists =
            FakeLists("sam").apply {
                seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 2, 0))
            }
        route(lists, shared = false, online = false) // a private list, also offline (LIST-04.4)
        compose.onNodeWithText("Delete").performClick()
        left shouldBe 1
        sending shouldBe emptyList()
        compose.onNodeWithText("Delete list?").assertDoesNotExist()
        runBlocking { lists.shown().map { it.id } } shouldBe emptyList()
    }

    private var left = 0
    private val sending = mutableListOf<Boolean>()

    /** The route of the list l1 over the open list, whose own host shows the message; its delete is asked about. */
    private fun route(
        lists: FakeLists,
        shared: Boolean,
        online: Boolean = true,
    ): DeleteListViewModel {
        val model = DeleteListViewModel(lists, FakeConnectivity(online), TestScope(UnconfinedTestDispatcher()))
        model.open("l1", "Games", 2, shared)
        val snackbar = SnackbarHostState()
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(OpenListUiState.Loading, snackbar = snackbar)
                DeleteListRoute(model, "l1", snackbar, sending::plusAssign) { left++ }
            }
        }
        return model
    }

    private fun sharedList() =
        FakeLists("sam", "h1").apply {
            seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", "h1", Instant.EPOCH, Instant.EPOCH, 2, 0))
        }

    // trace: M2-330 LIST-04.3 SYNC-03.1
    @Test
    @Config(qualifiers = "en")
    fun offlineASharedListStaysAndItsScreenSaysItNeedsAConnection() {
        val lists = sharedList()
        val model = route(lists, shared = true, online = false)
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("This needs a connection").assertIsDisplayed()
        compose.onNodeWithText("Delete list?").assertDoesNotExist()
        left to sending shouldBe (0 to listOf(true, false))
        model.open("l1", "Games", 2, shared = true) // again, while the message still shows
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("This needs a connection").assertIsDisplayed()
        left to sending shouldBe (0 to listOf(true, false, true, false))
        lists.all.map { it.id } shouldBe listOf("l1")
    }

    // trace: M2-330 LIST-04.3 SYNC-03.1
    @Test
    @Config(qualifiers = "da")
    fun aConnectionThatDropsAsTheDeleteIsSentIsSaidInDanishToo() {
        val lists = sharedList().apply { dropsFlag = true }
        route(lists, shared = true)
        compose.onNodeWithText("Slet").performClick()
        compose.onNodeWithText("Det kræver internetforbindelse").assertIsDisplayed()
        left to sending shouldBe (0 to listOf(true, false))
    }

    // trace: M2-330 LIST-04.1
    @Test
    @Config(qualifiers = "en")
    fun onlineASharedListIsLeftOnceItIsDeleted() {
        val lists = sharedList()
        route(lists, shared = true)
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        left to sending shouldBe (1 to listOf(true))
        compose.onNodeWithText("This needs a connection").assertDoesNotExist()
        lists.all shouldBe emptyList()
    }
}
