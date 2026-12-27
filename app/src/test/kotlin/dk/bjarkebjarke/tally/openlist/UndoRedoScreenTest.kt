package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemSteps
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.RefusedStep
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M3-05.2 ITEM-06.1 ITEM-06.3 ITEM-06.4 ITEM-06.8 ITEM-06.9 ITEM-07.1 ITEM-07.2 ITEM-07.4
// trace: M2-199.3.3.1 LIST-06.1 LIST-06.4

private fun list(
    count: Int,
    schema: Int = 1,
) = TallyList(
    "l1",
    ListKind.PLAIN,
    "Indkøb",
    "sam",
    null,
    Instant.EPOCH,
    Instant.EPOCH,
    count,
    0,
    schemaVersion = schema.toLong(),
)

private val milk = ListItem("1", "Milk", false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam")

private fun OpenList.idOf(name: String) = (this as OpenList.Open).items.single { it.name == name }.id

/** M3-05.2: Undo and Redo on the open list, over the fake's [dk.bjarkebjarke.tally.domain.list.ItemSteps]. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class UndoRedoScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val restartLoss = MutableSharedFlow<Unit>(replay = 1)
    private val pins = FakePinnedLists()
    private val archive = FakeArchivedLists(pins = pins)
    private val work = OpenListWork(pins = pins, lost = restartLoss, archive = archive)

    /** Holds an Undo back until a test completes it; completed for every other test. */
    private var gate = CompletableDeferred(Unit)
    private val gated =
        object : Items by items {
            override val steps =
                object : ItemSteps by items.steps {
                    override suspend fun undo(listId: String): ItemStep {
                        gate.await()
                        return items.steps.undo(listId)
                    }
                }
        }
    private val model = OpenListViewModel(gated, FakeLastOpenedStore(), me, FakeHouseholdDetails(), work) { 9_000L }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())
    private var shown by mutableStateOf(true)

    private fun show(
        list: TallyList = list(1),
        item: ListItem = milk,
    ) {
        items.seed(list, listOf(item))
        compose.setContent {
            TallyTheme(false) {
                if (shown) OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> })
            }
        }
        compose.waitForIdle()
    }

    private fun undo() = compose.onNodeWithContentDescription("Undo")

    private fun redo() = compose.onNodeWithContentDescription("Redo")

    private fun tap(button: String) {
        compose.onNodeWithContentDescription(button).performClick()
        compose.waitForIdle()
    }

    private fun says(text: String) = compose.onNodeWithText(text).assertIsDisplayed()

    private fun tick() {
        runBlocking { items.setHave("l1", "1", true) }
        compose.waitForIdle()
    }

    private fun choose(entry: String) {
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText(entry).performClick()
        compose.waitForIdle()
    }

    @Test
    fun anArchivedListHasUndoAndBringBackAndTheirMessagesTakeEachOthersPlace() {
        archive.ids = setOf("l1")
        show()
        tick()
        tap("Undo")
        undo().assertIsNotEnabled()
        redo().assertIsEnabled()
        choose("Bring back")
        says("List brought back")
        tap("Redo")
        (model.notice.value is OpenListNotice.Stepped) shouldBe true
        undo().assertIsEnabled()
    }

    @Test
    fun archiveAfterAnUndoLeavesTheListAndSaysWhereItIsOnly() {
        show()
        tick()
        tap("Undo")
        choose("Archive list")
        model.uiState.value shouldBe OpenListUiState.Archived
        shown = false
        compose.waitForIdle()
        model.homeNotice.value?.notice shouldBe OpenListNotice.ListArchived("l1", "Indkøb")
        model.notice.value shouldBe null
    }

    private fun remove() {
        compose.runOnIdle { model.remove("1") }
        compose.waitForIdle()
    }

    @Test
    fun bothAreOffWithNothingToUndo() {
        show()
        undo().assertIsNotEnabled()
        redo().assertIsNotEnabled()
    }

    @Test
    fun undoTakesBackATickAndRedoPutsItOnAgain() {
        show()
        tick()
        redo().assertIsNotEnabled()
        tap("Undo")
        says("Undone: “Milk” ticked")
        undo().assertIsNotEnabled()
        redo().assertIsEnabled()
        tap("Redo")
        says("Redone: “Milk” ticked")
        redo().assertIsNotEnabled()
    }

    @Test
    fun theButtonsStayOnAnEmptyListAndUndoClosesTheSnackbarOfTheRemoval() {
        show()
        remove()
        says("“Milk” removed")
        tap("Undo")
        compose.onNodeWithText("“Milk” removed").assertDoesNotExist()
        says("“Milk” is back")
        compose.runOnIdle { model.dismissNotice() }
        model.notice.value shouldBe null
        tap("Redo")
        says("Redone: “Milk” removed")
        compose.onNodeWithText("This list is empty").assertIsDisplayed()
    }

    @Test
    fun anUndoOfSomethingElseKeepsTheSnackbarOfTheRemoval() {
        show()
        runBlocking { items.add("l1", ItemFields("Bread"), false) }
        remove()
        runBlocking { items.setHave("l1", items.open("l1").first().idOf("Bread"), true) }
        compose.waitForIdle()
        tap("Undo")
        says("Undone: “Bread” ticked")
        compose.runOnIdle { model.dismissNotice() }
        compose.waitForIdle()
        says("“Milk” removed")
    }

    @Test
    fun anUndoThatBringsBackAnotherItemKeepsTheSnackbarOfTheRemoval() {
        show()
        runBlocking { items.add("l1", ItemFields("Bread"), false) }
        remove()
        runBlocking { items.delete("l1", items.open("l1").first().idOf("Bread")) }
        compose.waitForIdle()
        tap("Undo")
        says("“Bread” is back")
        compose.runOnIdle { model.dismissNotice() }
        compose.waitForIdle()
        says("“Milk” removed")
    }

    @Test
    fun theTapClearsTheMessageAtOnceAndALateAnswerSaysNothingOnAnotherList() {
        show()
        tick()
        compose.runOnIdle { model.setPinned(true) }
        compose.waitForIdle()
        model.notice.value shouldBe OpenListNotice.Pinned
        gate = CompletableDeferred()
        tap("Undo")
        model.notice.value shouldBe null
        items.seed(list(0).copy(id = "l2"))
        compose.runOnIdle { model.open("l2") }
        gate.complete(Unit)
        compose.waitForIdle()
        model.notice.value shouldBe null
    }

    @Test
    fun undoTakesBackAnAddAndARename() {
        show()
        runBlocking { items.save("l1", milk, ItemFields("Oat milk"), false) }
        compose.waitForIdle()
        tap("Undo")
        says("Undone: “Milk” renamed to “Oat milk”")
        runBlocking { items.add("l1", ItemFields("Bread"), false) }
        compose.waitForIdle()
        tap("Undo")
        says("Undone: “Bread” added")
    }

    @Test
    fun aStepAndAPinReplaceEachOthersMessage() {
        show()
        tick()
        compose.runOnIdle { model.setPinned(true) }
        tap("Undo")
        says("Undone: “Milk” ticked")
        compose.runOnIdle { model.setPinned(false) }
        compose.waitForIdle()
        model.notice.value shouldBe OpenListNotice.Unpinned
    }

    @Test
    fun aStepAndABringBackReplaceEachOthersMessage() {
        show()
        tick()
        tap("Undo")
        says("Undone: “Milk” ticked")
        compose.runOnIdle { model.setArchived(false) }
        compose.waitForIdle()
        model.notice.value shouldBe OpenListNotice.BroughtBack
        tap("Redo")
        says("Redone: “Milk” ticked")
    }

    @Test
    fun aStepWithNothingToTakeSaysNothing() {
        show()
        compose.runOnIdle { model.step(redo = false) }
        compose.waitForIdle()
        model.notice.value shouldBe null
    }

    @Test
    fun aRemovalAfterAStepShowsItsSnackbarAtOnce() {
        show()
        tick()
        tap("Undo")
        remove()
        says("“Milk” removed")
    }

    @Test
    fun whatSomeoneElseChangedSinceIsNotTakenBack() {
        show()
        tick()
        items.seed(list(1), listOf(milk.copy(have = false, updatedBy = "anna", updatedAt = Instant.ofEpochSecond(50))))
        compose.waitForIdle()
        tap("Undo")
        says("Not undone: someone else changed “Milk”")
    }

    @Test
    fun aStepDoesNotCoverTheMessageOfChangesLostOverARestart() {
        show()
        tick()
        restartLoss.tryEmit(Unit)
        compose.waitForIdle()
        model.notice.value shouldBe OpenListNotice.ChangesLost
        tap("Undo")
        model.notice.value shouldBe OpenListNotice.ChangesLost
        redo().assertIsEnabled() // the step was taken, and is not said
    }

    @Test
    fun theMessageOfARefusedStepReplacesTheStepsAndNoTapReplacesIt() {
        show()
        tick()
        tap("Undo")
        val refused = RefusedStep("Milk", redo = false)
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.Stale, step = refused))
        compose.waitForIdle()
        says("Not undone: someone else changed “Milk”")
        gate = CompletableDeferred() // a tap that waits for the check of a refused change
        tap("Redo")
        model.notice.value shouldBe OpenListNotice.NotStepped(refused)
        tap("Undo")
        gate.complete(Unit)
        compose.waitForIdle()
        model.notice.value shouldBe OpenListNotice.NotStepped(refused)
    }

    @Test
    fun aRemovalCannotBeUndoneOnAFullList() {
        show()
        remove()
        items.seed(list(CountedWrites.MAX_ITEMS))
        compose.waitForIdle()
        tap("Undo")
        says("This list is full")
        undo().assertIsEnabled()
    }

    @Test
    fun aReadOnlyListOffersNeither() {
        show(list(1, schema = 99))
        undo().assertDoesNotExist()
        redo().assertDoesNotExist()
    }

    @Test
    fun leavingTheListForgetsItsSteps() {
        show()
        tick()
        undo().assertIsEnabled()
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        undo().assertIsNotEnabled()
    }

    @Test
    fun severalStepsComeBackInTheOppositeOrder() {
        show()
        tick()
        remove()
        tap("Undo")
        says("“Milk” is back")
        tap("Undo")
        says("Undone: “Milk” ticked")
        tap("Redo")
        says("Redone: “Milk” ticked")
        tap("Redo")
        says("Redone: “Milk” removed")
    }

    @Test
    fun theSameMessageAgainIsANewOne() {
        show()
        tick()
        tap("Undo")
        val first = model.notice.value
        tap("Redo")
        tap("Undo")
        says("Undone: “Milk” ticked")
        model.notice.value shouldNotBe first
    }

    @Test
    fun aMessageOfSomethingLostIsNotReplacedByAStep() {
        show()
        tick()
        items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ItemRemoved))
        compose.waitForIdle()
        tap("Undo")
        says("This item was removed")
        redo().assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "da")
    fun theButtonsAreNamedInDanish() {
        show()
        compose.onNodeWithContentDescription("Fortryd").assertExists()
        compose.onNodeWithContentDescription("Gentag").assertExists()
    }

    @Test
    fun aStepMessageDoesNotFollowToTheHome() {
        show()
        tick()
        tap("Undo")
        shown = false
        compose.waitForIdle()
        model.homeNotice.value shouldBe null
        model.notice.value shouldBe null
    }
}
