package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-197.5 LIST-05.1
// trace: M2-199.3.3.1 LIST-06.1 LIST-06.4
// trace: M2-79 SYNC-02.6
// trace: M2-79.2 SYNC-02.6
// trace: M2-32 ITEM-01.1 ITEM-01.3 ITEM-01.8 ITEM-01.9 ITEM-02.1
// trace: M2-31 ITEM-04.1 ITEM-05.1 ITEM-05.5 LIST-02.1

private fun list(
    id: String,
    name: String = "Indkøb",
    kind: ListKind = ListKind.PLAIN,
) = TallyList(id, kind, name, "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(
    id: String,
    name: String,
) = ListItem(id, name, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")

/** M2-31: the open list's route opens the list it is given, leaves it when it is gone and passes the callbacks on. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val rechecks = UpdateRechecks()
    private val lost = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var told = 0
    private val pins = FakePinnedLists()
    private val archive = FakeArchivedLists(pins = pins)
    private val work = OpenListWork(rechecks, lost = RestartLoss(lost) { told++ }, pins = pins, archive = archive)
    private val model = OpenListViewModel(items, opened, me, FakeHouseholdDetails(), work) { 9_000L }

    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    private var backs = 0
    private var shownLists = 0
    private var id by mutableStateOf("l1")
    private var covered by mutableStateOf(false)

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, id, sheet, onBack = { backs++ }, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> }, covered = covered, onShowLists = { shownLists++ })
            }
        }

    private fun names() = (runBlocking { items.open("l1").first() } as OpenList.Open).items.map { it.name }

    @Test
    fun opensTheListItIsGivenAndStoresWhenItWasOpened() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Indkøb").assertIsDisplayed()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        opened.times shouldBe mapOf("l1" to 9_000L)
        backs shouldBe 0
    }

    @Test
    fun pinInTheMenuPinsTheList() {
        items.seed(list("l1"), emptyList())
        show()
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Pin list").performClick()
        compose.waitForIdle()
        pins.ids shouldBe setOf("l1")
    }

    @Test
    fun archiveInTheMenuArchivesTheListAndShowsTheListsScreen() {
        items.seed(list("l1"), emptyList())
        show()
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Archive list").performClick()
        compose.waitForIdle()
        archive.ids shouldBe setOf("l1")
        shownLists shouldBe 1
        backs shouldBe 0
    }

    @Test
    fun bringBackInTheMenuStaysOnTheList() {
        items.seed(list("l1"), emptyList())
        archive.ids = setOf("l1")
        show()
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Bring back").performClick()
        compose.waitForIdle()
        archive.ids shouldBe emptySet()
        shownLists shouldBe 0
        backs shouldBe 0
    }

    @Test
    fun aNewListOpensOnTheEmptyState() {
        items.seed(list("l1", "Movies"))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("This list is empty").assertIsDisplayed()
    }

    @Test
    fun aListThatIsGoneIsLeftOnceAndNotStamped() {
        show()
        compose.waitForIdle()
        backs shouldBe 1
        opened.times shouldBe emptyMap()
    }

    @Test
    fun aListDeletedWhileOpenIsLeft() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        backs shouldBe 0
        items.seed(list("l1").copy(deleting = true))
        compose.waitForIdle()
        backs shouldBe 1
        compose.onNodeWithText("This list is no longer available").assertDoesNotExist() // the home says it
    }

    @Test
    fun anotherIdOpensThatList() {
        items.seed(list("l1"))
        items.seed(list("l2", "Film"))
        show()
        compose.waitForIdle()
        id = "l2"
        compose.waitForIdle()
        compose.onNodeWithText("Film").assertIsDisplayed()
        opened.times shouldBe mapOf("l1" to 9_000L, "l2" to 9_000L)
    }

    @Test
    fun addItemOpensTheAddSheetAndTwoItemsAddedInARowAreBothInTheListWithTheSheetStillOpen() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Add item").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextInput("Bread")
        compose.onNodeWithText("Add").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextInput("Eggs")
        compose.onNodeWithText("Add").performClick()
        compose.waitForIdle()
        names().toSet() shouldBe setOf("Milk", "Bread", "Eggs")
        compose.onNodeWithText("Done").assertIsDisplayed() // the sheet is still open
    }

    @Test
    fun theEmptyStatesAddItemOpensTheAddSheetToo() {
        items.seed(list("l1"))
        show()
        compose.waitForIdle()
        compose.onAllNodesWithText("Add item").onLast().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Done").assertIsDisplayed()
    }

    @Test
    fun aCollectionsAddSheetAsksForTheYearsAndAPlainOneDoesNot() {
        items.seed(list("l1", kind = ListKind.COLLECTION))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Add item").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Release year").assertIsDisplayed()
    }

    @Test
    fun doneClosesTheAddSheetAndWritesNothing() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Add item").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextInput("Bread")
        compose.onNodeWithText("Done").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Done").assertDoesNotExist()
        names() shouldBe listOf("Milk")
    }

    @Test
    fun aRowTapOpensTheEditSheetARenameAndSaveShowTheNewName() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextReplacement("Oat milk")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Oat milk").assertIsDisplayed()
        compose.onNodeWithText("Save").assertDoesNotExist()
        compose.onNodeWithText("This item was removed").assertDoesNotExist()
        names() shouldBe listOf("Oat milk")
    }

    // trace: M2-128.3 SYNC-02.3
    @Test
    fun savingAnEditOfAnItemAnotherMemberRemovedMeanwhileSaysSo() {
        items.seed(list("l1"), listOf(item("1", "Milk"), item("2", "Eggs")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextReplacement("Oat milk")
        items.seed(list("l1"), listOf(item("2", "Eggs"))) // another member removes it
        compose.waitForIdle()
        compose.onNodeWithText("This item was removed").assertDoesNotExist() // not before the save loses the edit
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Save").assertDoesNotExist()
        compose.onNodeWithText("This item was removed").assertIsDisplayed()
        names() shouldBe listOf("Eggs")
    }

    @Test
    fun cancelClosesTheEditSheetAndWritesNothing() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextReplacement("Oat milk")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Save").assertDoesNotExist()
        names() shouldBe listOf("Milk")
    }

    @Test
    fun theHintLooksAtAnItemTheFilterHides() {
        items.seed(list("l1"), listOf(item("1", "Milk").copy(have = true), item("2", "Bread")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Missing").performClick()
        compose.onNodeWithText("Milk").assertDoesNotExist()
        compose.onNodeWithText("Add item").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Name").performTextInput("milk")
        compose.onNodeWithText("Already in this list").assertIsDisplayed()
    }

    /** R1-01: Loading is not Gone: a sheet that is open while the list is still being read keeps its text. */
    @Test
    fun theSheetKeepsItsTextWhileTheListIsStillBeingRead() {
        val reading = MutableStateFlow(true)
        val slow =
            object : Items by items {
                override fun open(listId: String) =
                    reading.flatMapLatest { wait -> if (wait) flowOf(OpenList.Loading) else items.open(listId) }
            }
        val slowSheet = ItemSheetViewModel(slow, { 9_000L }, SavedStateHandle())
        val slowModel = OpenListViewModel(slow, opened, me, FakeHouseholdDetails()) { 9_000L }
        items.seed(list("l1"), listOf(item("1", "Milk")))
        slowSheet.openAdd("l1", ListKind.PLAIN, emptyList())
        slowSheet.setName("Bre")
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(slowModel, "l1", slowSheet, onBack = { backs++ }, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> })
            }
        }
        compose.waitForIdle()
        slowSheet.uiState.value.name shouldBe "Bre"
        reading.value = false
        compose.waitForIdle()
        slowSheet.uiState.value.name shouldBe "Bre"
        compose.onNodeWithText("Done").assertIsDisplayed()
        backs shouldBe 0
    }

    /** R2-01: leaving the route for real takes its sheet along: the next open of a list does not start with it. */
    @Test
    fun leavingTheRouteWithASheetOpenClosesIt() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        var shown by mutableStateOf(true)
        compose.setContent {
            TallyTheme(false) {
                if (shown) {
                    OpenListRoute(model, "l1", sheet, onBack = { backs++ }, onRename = {}, onDelete = {
                        _,
                        _,
                        ->
                    }, onShare = { _, _ -> })
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Add item").performClick()
        compose.waitForIdle()
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        sheet.uiState.value.target shouldBe null
        compose.onNodeWithText("Done").assertDoesNotExist()
    }

    @Test
    fun theSheetClosesWhenTheListIsGone() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Add item").performClick()
        compose.waitForIdle()
        items.seed(list("l1").copy(deleting = true))
        compose.waitForIdle()
        sheet.uiState.value.target shouldBe null
    }

    @Test
    fun theBoxTicksTheItemWithoutLeavingTheList() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("I have it: Milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("1 of 1").assertIsDisplayed()
        compose.onNodeWithText("Save").assertDoesNotExist()
    }

    /** R1-01: a rotation (or theme or language change) keeps the filter and the open list, and stamps the time once. */
    @Test
    fun aConfigurationChangeKeepsTheFilterAndStampsOnce() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        val clock = ArrayDeque(listOf(1L, 2L, 3L))
        val rotating = OpenListViewModel(items, opened, me, FakeHouseholdDetails()) { clock.removeFirst() }
        val tester = StateRestorationTester(compose)
        tester.setContent {
            TallyTheme(
                false,
            ) {
                OpenListRoute(rotating, "l1", sheet, onBack = { backs++ }, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> }, changingConfigurations = { true })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Missing").performClick()
        compose.onNodeWithText("Missing").assertIsSelected()
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithText("Missing").assertIsSelected()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        opened.times shouldBe mapOf("l1" to 1L)
        backs shouldBe 0
    }

    @Test
    fun leavingTheRouteForRealClosesTheListSoTheNextOpenStartsAgain() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        var shown by mutableStateOf(true)
        compose.setContent {
            TallyTheme(false) {
                if (shown) {
                    OpenListRoute(model, "l1", sheet, onBack = { backs++ }, onRename = {}, onDelete = {
                        _,
                        _,
                        ->
                    }, onShare = { _, _ -> })
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Have").performClick()
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        compose.onNodeWithText("Have").assertIsSelected() // M2-170: the list opens the way it was left
        compose.onNodeWithText("Milk").assertDoesNotExist()
        opened.times shouldBe mapOf("l1" to 9_000L)
    }

    @Test
    fun theOfflineFlagReachesTheScreenAndTheBannerGoesWithIt() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        var banner by mutableStateOf(BannerState.Offline)
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, "l1", sheet, onBack = {}, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> }, banner = banner)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
        banner = BannerState.None
        compose.waitForIdle()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
    }

    @Test
    fun noBannerOnTheOpenListByDefault() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
    }

    // trace: M2-33 ITEM-03.1 SYNC-02.3
    @Test
    fun removeFromTheEditSheetShowsUndoAndUndoBringsTheItemBack() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Remove").performClick()
        compose.waitForIdle()
        names() shouldBe emptyList()
        compose.onNodeWithText("Save").assertDoesNotExist()
        compose.onNodeWithText("“Milk” removed").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(60_000) // it stays until acted on
        compose.onNodeWithText("“Milk” removed").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        names() shouldBe listOf("Milk")
        compose.onNodeWithText("“Milk” removed").assertDoesNotExist()
    }

    @Test
    fun anItemRemovedByAnotherMemberIsToldInTheSnackbar() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ItemRemoved))
        compose.waitForIdle()
        compose.onNodeWithText("This item was removed").assertIsDisplayed()
    }

    @Test
    fun aFullListIsToldInTheSnackbar() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ListFull))
        compose.waitForIdle()
        compose.onNodeWithText("The list is full: 1 item was not added").assertIsDisplayed()
    }

    // M2-79 (V4): changes the live rules rejected again after their resend are told of in one message, and the update
    // gate is read again: the app may be older than the live minimum.
    @Test
    fun changesDroppedAfterTheirResendAreToldInOneSnackbarAndTheUpdateGateIsReadAgain() {
        var reads = 0
        val gate = rechecks.rechecked { flow { emit(reads++ > 0) } }
        val reading = CoroutineScope(UnconfinedTestDispatcher()).launch { gate.updateRequired().collect {} }
        items.seed(list("l1"), listOf(item("1", "Milk"), item("2", "Eggs")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.Rejected))
        compose.waitForIdle()
        compose.onNodeWithText("1 change could not be saved").assertIsDisplayed()
        items.denials.tryEmit(ItemDenial("l1", "2", DeniedWrite.Rejected))
        compose.waitForIdle()
        compose.onNodeWithText("2 changes could not be saved").assertIsDisplayed()
        compose.onNodeWithText("1 change could not be saved").assertDoesNotExist()
        reading.cancel()
        reads shouldBe 3 // the first read and one per dropped change
    }

    @Test
    fun aChangeDroppedOnAnotherListIsNotToldHereButTheGateIsReadAgain() {
        var reads = 0
        val gate = rechecks.rechecked { flow { emit(reads++ > 0) } }
        val reading = CoroutineScope(UnconfinedTestDispatcher()).launch { gate.updateRequired().collect {} }
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l2", "1", DeniedWrite.Rejected))
        compose.waitForIdle()
        compose.onNodeWithText("1 change could not be saved").assertDoesNotExist()
        reading.cancel()
        reads shouldBe 2
    }

    // trace: M2-372 SYNC-01.5
    // trace: M2-375 SYNC-01.6
    // The server was not asked, so the app is not too old; and the gate's read would write to the phone that is full.
    @Test
    fun aChangeThePhoneHasNoRoomForIsToldOfButDoesNotReadTheUpdateGateAgain() {
        var reads = 0
        val gate = rechecks.rechecked { flow { emit(reads++ > 0) } }
        val reading = CoroutineScope(UnconfinedTestDispatcher()).launch { gate.updateRequired().collect {} }
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial.noRoom("l1", "1"))
        compose.waitForIdle()
        compose.onNodeWithText("Your phone is out of storage. The change was not saved.").assertIsDisplayed()
        reading.cancel()
        reads shouldBe 1 // the first read only
    }

    // M2-79 (V4) negative case: only a rejected change may be an old app, so no other denial reads config/app again.
    @Test
    fun denialsThatAreNotRejectedDoNotReadTheUpdateGateAgain() {
        var reads = 0
        val gate = rechecks.rechecked { flow { emit(reads++ > 0) } }
        val reading = CoroutineScope(UnconfinedTestDispatcher()).launch { gate.updateRequired().collect {} }
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ItemRemoved))
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ListFull))
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost))
        compose.waitForIdle()
        reading.cancel()
        reads shouldBe 1 // the first read only
    }

    // trace: M2-213 SYNC-02.7
    // trace: M2-213.4.1
    @Test
    fun whatWasLostWaitsUntilNoSheetOrDialogIsOverTheList() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Milk").performClick()
        lost.tryEmit(Unit)
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ItemRemoved) { told++ })
        compose.mainClock.advanceTimeBy(20_000)
        told shouldBe 0
        covered = true
        sheet.close()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(20_000)
        told shouldBe 0
        covered = false
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Sort order").performClick()
        compose.mainClock.advanceTimeBy(20_000)
        told shouldBe 0 // the Sort order dialog is over the list too
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(20_000)
        told shouldBe 2
        covered = true
        model.remove("1")
        compose.waitForIdle()
        compose.onNodeWithText("Undo").assertIsDisplayed() // it does not run out
    }

    @Test
    fun aMessageThatEndsInTheBackgroundDoesNotTakeANewerOneWithIt() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        lost.tryEmit(Unit)
        compose.waitForIdle()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.Rejected))
        compose.mainClock.advanceTimeBy(20_000)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("1 change could not be saved").assertIsDisplayed()
        told shouldBe 1
    }

    // SYNC-02.4/02.5 outrank SYNC-02.6: a dropped change that comes with the loss of the list does not hide the loss.
    @Test
    fun aDroppedChangeAfterTheListWasLostLeavesTheListGoneMessage() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost))
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.Rejected))
        compose.waitForIdle()
        model.notice.value shouldBe OpenListNotice.ListGone
    }

    @Test
    fun aDroppedChangeAfterTheMessageWasDismissedCountsFromOneAgain() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.Rejected))
        compose.waitForIdle()
        model.dismissNotice()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.Rejected))
        compose.waitForIdle()
        compose.onNodeWithText("1 change could not be saved").assertIsDisplayed()
    }

    @Test
    fun anAccessLostDenialLeavesTheList() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost))
        compose.waitForIdle()
        backs shouldBe 1
    }

    @Test
    fun dismissingTheUndoSnackbarClearsItWithoutRestoring() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Remove").performClick()
        compose.waitForIdle()
        // the Material label carries direction marks around its text
        compose.onNode(hasContentDescription("Dismiss", substring = true), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("“Milk” removed").assertDoesNotExist()
        names() shouldBe emptyList()
    }

    // trace: M2-33 ITEM-03.1
    @Test
    fun aShareMessageShowsOverAPendingUndoWithoutDroppingIt() {
        val host = SnackbarHostState()
        val removed = OpenListNotice.Removed(item("1", "Milk"))
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(OpenListUiState.Loading, notice = removed, snackbar = host)
                LaunchedEffect(Unit) { host.showSnackbar("This needs a connection") }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("This needs a connection").assertIsDisplayed()
        compose.onNodeWithText("“Milk” removed").assertIsDisplayed()
    }
}
