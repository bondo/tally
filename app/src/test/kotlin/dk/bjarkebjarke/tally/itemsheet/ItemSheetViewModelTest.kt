package dk.bjarkebjarke.tally.itemsheet

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearError
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-95 ITEM-01.10
// trace: M2-32.2 ITEM-01.1 ITEM-01.4 ITEM-01.5 ITEM-01.6 ITEM-01.7 ITEM-01.8 ITEM-01.9 ITEM-02.1 ITEM-02.2 ITEM-02.3

private val NOW_2026 = Instant.parse("2026-06-01T00:00:00Z").toEpochMilli()

private fun list(
    kind: ListKind = ListKind.PLAIN,
    count: Int = 0,
) = TallyList("l1", kind, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, count, 0)

private fun item(
    id: String,
    name: String,
    have: Boolean = false,
    year: Int? = null,
    reYear: Int? = null,
) = ListItem(id, name, have, year, reYear, "sam", Instant.EPOCH, Instant.EPOCH, "sam")

/** M2-32.2: the item sheet's view model over [FakeItems]. */
@OptIn(ExperimentalCoroutinesApi::class)
class ItemSheetViewModelTest {
    private val fake = FakeItems("sam")

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model() = ItemSheetViewModel(fake, { NOW_2026 }, SavedStateHandle())

    private suspend fun stored(): OpenList.Open = fake.open("l1").first() as OpenList.Open

    private suspend fun names() = stored().items.map { it.name }

    private fun ItemSheetViewModel.state() = uiState.value

    @Test
    fun theLargestYearForTheYearErrorIsFiftyYearsAheadOfTheClockOnBothSheets() {
        val m = model()
        m.state().maxYear shouldBe 2076
        m.openAdd("l1", ListKind.COLLECTION, emptyList())
        m.state().maxYear shouldBe 2076
        m.openEdit("l1", ListKind.COLLECTION, item("1", "Alien"), emptyList())
        m.state().maxYear shouldBe 2076
    }

    @Test
    fun addWritesAnItemNotHadAndLeavesTheInputOpenAndEmpty() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("Milk")
            m.add()
            stored().items.map { it.name to it.have } shouldBe listOf("Milk" to false)
            m.state().target shouldBe ItemSheetTarget.Add("l1", ListKind.PLAIN)
            m.state().name shouldBe ""
        }

    // trace: M2-313 ITEM-01.8
    @Test
    fun theAddedNameIsKeptUntilAFieldIsEditedOrAnAddIsRefused() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.COLLECTION, emptyList()) }
            val edits = listOf(m::setName, m::setReleaseYear, m::setReReleaseYear)
            edits.forEachIndexed { index, edit ->
                m.setName("Milk")
                m.add()
                m.state().addedName shouldBe "Milk"
                m.state().addedCount shouldBe index + 1
                edit("1")
                m.state().addedName shouldBe null
                m.setName("")
                m.setReleaseYear("")
                m.setReReleaseYear("")
            }
            m.setName("Milk")
            m.add()
            m.add() // empty name: refused
            m.state().addedName shouldBe null
            m.openAdd("l1", ListKind.COLLECTION, emptyList())
            m.state().addedCount shouldBe 0
        }

    @Test
    fun theAddSheetStartsWithTheHaveBoxUnchecked() {
        val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
        m.state().have shouldBe false
    }

    @Test
    fun anItemAddedWithTheHaveBoxTickedIsSavedAsHadAndCountedInTheProgress() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("Milk")
            m.setHave(true)
            m.add()
            val open = stored()
            open.items.map { it.name to it.have } shouldBe listOf("Milk" to true)
            open.list.haveCount shouldBe 1
            open.list.itemCount shouldBe 1
        }

    @Test
    fun theHaveBoxResetsToUncheckedForTheNextItemWhileTheSheetStaysOpen() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("Milk")
            m.setHave(true)
            m.add()
            m.state().have shouldBe false
            m.state().target shouldBe ItemSheetTarget.Add("l1", ListKind.PLAIN)
            m.setName("Bread")
            m.add()
            stored().items.map { it.name to it.have } shouldBe listOf("Milk" to true, "Bread" to false)
            stored().list.haveCount shouldBe 1
        }

    @Test
    fun anInvalidAddWritesNothingAndKeepsTheTickedBox() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setHave(true)
            m.add() // empty name: nothing written
            m.state().have shouldBe true
            names() shouldBe emptyList()
        }

    @Test
    fun itemsAddedInARowAreAllInTheListWithTheSheetStillOpen() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("Milk")
            m.add()
            m.setName("Bread")
            m.add()
            names() shouldBe listOf("Milk", "Bread")
            m.state().target shouldBe ItemSheetTarget.Add("l1", ListKind.PLAIN)
        }

    @Test
    fun anEmptyNameWritesNothingShowsTheErrorAndTheErrorClearsOnTyping() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("   ")
            m.add()
            names() shouldBe emptyList()
            m.state().errors.name shouldBe NameError.Empty
            m.setName("M") // the error goes when its field changes
            m.state().errors.name shouldBe null
        }

    @Test
    fun aYearOutOfRangeWritesNothingAndTheErrorClearsWhenThatFieldChanges() =
        runTest {
            fake.seed(list(ListKind.COLLECTION))
            val m = model().apply { openAdd("l1", ListKind.COLLECTION, emptyList()) }
            m.setName("Alien")
            m.setReleaseYear("1800")
            m.setReReleaseYear("abc")
            m.add()
            names() shouldBe emptyList()
            m.state().errors.releaseYear shouldBe YearError.OutOfRange
            m.state().errors.reReleaseYear shouldBe YearError.OutOfRange
            m.setReleaseYear("1979")
            m.state().errors.releaseYear shouldBe null
            m.state().errors.reReleaseYear shouldBe YearError.OutOfRange
        }

    @Test
    fun eitherYearAloneIsSavedAndTheTwoYearsNeedNoOrder() =
        runTest {
            fake.seed(list(ListKind.COLLECTION))
            val m = model().apply { openAdd("l1", ListKind.COLLECTION, emptyList()) }
            m.setName("A")
            m.setReleaseYear("1990")
            m.add()
            m.setName("B")
            m.setReReleaseYear("2000")
            m.add()
            m.setName("C")
            m.setReleaseYear("2000")
            m.setReReleaseYear("1990")
            m.add()
            stored().items.map { Triple(it.name, it.releaseYear, it.reReleaseYear) } shouldBe
                listOf(Triple("A", 1990, null), Triple("B", null, 2000), Triple("C", 2000, 1990))
        }

    @Test
    fun theHintShowsWhileTypingFollowsTheItemsPassedAndTheAddStillHappens() =
        runTest {
            fake.seed(list(), listOf(item("1", "Milk")))
            val m = model().apply { openAdd("l1", ListKind.PLAIN, listOf(item("1", "Milk"))) }
            m.setName("  milk ")
            m.state().duplicateHint shouldBe true
            m.add()
            names() shouldBe listOf("Milk", "milk")
            m.setName("Bread")
            m.state().duplicateHint shouldBe false
            m.listItems(listOf(item("2", "Bread"))) // the hint follows the items the caller passes
            m.state().duplicateHint shouldBe true
        }

    @Test
    fun aFullListKeepsTheTextAndSetsTheFlagUntilTheTextChanges() =
        runTest {
            fake.seed(list(count = 2_000), List(2_000) { item("i$it", "n$it") })
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("One more")
            m.add()
            m.state().listFull shouldBe true
            m.state().name shouldBe "One more"
            m.state().target shouldBe ItemSheetTarget.Add("l1", ListKind.PLAIN)
            stored().items.size shouldBe 2_000
            m.setName("One more!")
            m.state().listFull shouldBe false
        }

    @Test
    fun aFullListMessageStaysWhenAFieldReportsTheTextItAlreadyHas() =
        runTest {
            fake.seed(list(count = 2_000), List(2_000) { item("i$it", "n$it") })
            val m = model().apply { openAdd("l1", ListKind.COLLECTION, emptyList()) }
            m.setName("One more")
            m.add()
            m.state().listFull shouldBe true
            // A cursor or composing-region change reports the same text again (R1-01 of PR 987).
            m.setName("One more")
            m.setReleaseYear("")
            m.setReReleaseYear("")
            m.state().listFull shouldBe true
        }

    @Test
    fun aFailedAddKeepsTheText() =
        runTest {
            val m = model().apply { openAdd("nope", ListKind.PLAIN, emptyList()) }
            m.setName("Milk")
            m.add()
            m.state().name shouldBe "Milk"
            m.state().target shouldBe ItemSheetTarget.Add("nope", ListKind.PLAIN)
        }

    /** [fake] on a phone with no room for an add, which says so when [gate] completes. */
    private fun full(gate: CompletableDeferred<Unit> = CompletableDeferred(Unit)) =
        object : Items by fake {
            override suspend fun add(
                listId: String,
                fields: ItemFields,
                have: Boolean,
            ): ItemAdd = gate.await().let { ItemAdd.NoRoom }
        }

    // trace: M2-372 SYNC-01.5
    @Test
    fun anAddThePhoneHasNoRoomForClosesTheSheetSoTheMessageBehindItShows() =
        runTest {
            val m = ItemSheetViewModel(full(), { NOW_2026 }, SavedStateHandle())
            m.openAdd("l1", ListKind.PLAIN, emptyList())
            m.setName("Milk")
            m.add()
            m.state() shouldBe model().state()
        }

    @Test
    fun doneClosesWithoutWritingAndDropsTheText() =
        runTest {
            fake.seed(list())
            val m = model().apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("Milk")
            m.close()
            m.state() shouldBe model().state() // no sheet, as at first
            names() shouldBe emptyList()
        }

    @Test
    fun theEditSheetStartsFromTheItemAndCancelWritesNothing() =
        runTest {
            val milk = item("1", "Milk", have = true, year = 1999, reYear = 2005)
            fake.seed(list(ListKind.COLLECTION), listOf(milk))
            val m = model().apply { openEdit("l1", ListKind.COLLECTION, milk, listOf(milk)) }
            m.state().let { listOf(it.name, it.releaseYear, it.reReleaseYear, it.have) } shouldBe
                listOf("Milk", "1999", "2005", true)
            m.state().duplicateHint shouldBe false // the edited item is ignored
            m.setName("Oat")
            m.close() // Cancel
            m.state().target shouldBe null
            names() shouldBe listOf("Milk")
        }

    @Test
    fun aRenameAndSaveShowTheNewNameAndCloseTheSheet() =
        runTest {
            val milk = item("1", "Milk")
            fake.seed(list(), listOf(milk))
            val m = model().apply { openEdit("l1", ListKind.PLAIN, milk, listOf(milk)) }
            m.setName("Oat milk")
            m.save()
            names() shouldBe listOf("Oat milk")
            m.state().target shouldBe null
        }

    @Test
    fun anEmptyNameOnSaveWritesNothingAndKeepsTheSheet() =
        runTest {
            val milk = item("1", "Milk")
            fake.seed(list(), listOf(milk))
            val m = model().apply { openEdit("l1", ListKind.PLAIN, milk, listOf(milk)) }
            m.setName("")
            m.save()
            names() shouldBe listOf("Milk")
            m.state().errors.name shouldBe NameError.Empty
            m.state().target shouldBe ItemSheetTarget.Edit("l1", ListKind.PLAIN, milk)
        }

    @Test
    fun aClearedYearSavesAsNone() =
        runTest {
            val alien = item("1", "Alien", year = 1979, reYear = 2003)
            fake.seed(list(ListKind.COLLECTION), listOf(alien))
            val m = model().apply { openEdit("l1", ListKind.COLLECTION, alien, listOf(alien)) }
            m.setReleaseYear("")
            m.save()
            stored().items.single().let { it.releaseYear to it.reReleaseYear } shouldBe (null to 2003)
        }

    @Test
    fun theHaveBoxIsSavedByTheSameSave() =
        runTest {
            val milk = item("1", "Milk")
            fake.seed(list(), listOf(milk))
            val m = model().apply { openEdit("l1", ListKind.PLAIN, milk, listOf(milk)) }
            m.setHave(true)
            m.save()
            stored().items.single().have shouldBe true
        }

    @Test
    fun saveSendsTheItemAsOpenedNotAsAnotherPhoneChangedItMeanwhile() =
        runTest {
            val milk = item("1", "Milk")
            fake.seed(list(), listOf(milk))
            val m = model().apply { openEdit("l1", ListKind.PLAIN, milk, listOf(milk)) }
            fake.seed(list(), listOf(milk.copy(name = "Skim milk"))) // another phone renames it
            m.setHave(true) // only the have differs from what the sheet opened with
            m.save()
            stored().items.single().let { it.name to it.have } shouldBe ("Skim milk" to true)
        }

    @Test
    fun aRemovedItemAndAFailedSaveBothCloseTheSheet() =
        runTest {
            val milk = item("1", "Milk")
            fake.seed(list(), emptyList())
            val m = model().apply { openEdit("l1", ListKind.PLAIN, milk, listOf(milk)) }
            m.save() // the item is not in the list: Removed
            m.state().target shouldBe null
            m.openEdit("nope", ListKind.PLAIN, milk, listOf(milk))
            m.save() // the list is not there: Failed
            m.state().target shouldBe null
        }

    /** [fake] whose add waits for [gate]: a write on its way. Save shares the guard, so this covers both. */
    private fun gated(gate: CompletableDeferred<Unit>) =
        object : Items by fake {
            override suspend fun add(
                listId: String,
                fields: ItemFields,
                have: Boolean,
            ): ItemAdd = gate.await().let { fake.add(listId, fields, have) }
        }

    @Test
    fun aSecondAddWhileTheFirstIsOnItsWayWritesNothingAndALaterAddWritesAgain() =
        runTest {
            fake.seed(list())
            val gate = CompletableDeferred<Unit>()
            val m =
                ItemSheetViewModel(gated(gate), {
                    NOW_2026
                }, SavedStateHandle()).apply { openAdd("l1", ListKind.PLAIN, emptyList()) }
            m.setName("Milk")
            m.add()
            m.add() // a double tap
            gate.complete(Unit)
            names() shouldBe listOf("Milk")
            m.setName("Bread")
            m.add() // the guard was reset
            names() shouldBe listOf("Milk", "Bread")
        }

    // trace: M2-329 ITEM-05.9
    @Test
    fun anAddThatAnswersAfterTheSheetClosedIsStillToldOf() =
        runTest {
            fake.seed(list())
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate, ListKind.PLAIN)
            var told: Pair<String, Boolean>? = null
            m.setName("Milk")
            m.setHave(true)
            m.add { listId, have -> told = listId to have }
            m.close()
            gate.complete(Unit)
            told shouldBe ("l1" to true)
        }

    // trace: M2-338 ITEM-01.8
    @Test
    fun aSpaceTypedAfterAddDoesNotKeepTheAddedName() =
        runTest {
            fake.seed(list())
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate, ListKind.PLAIN)
            m.setName("Milk")
            m.add()
            m.setName("Milk ")
            gate.complete(Unit)
            m.state().name shouldBe ""
        }

    // trace: M2-338 ITEM-01.8
    @Test
    fun aNameThatIsTheAddedOneByTheNameRulesIsEmptied() =
        runTest {
            fake.seed(list())
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate, ListKind.PLAIN)
            m.setName("Milk\u0085") // a pasted next-line character, which String.trim() keeps
            m.add()
            gate.complete(Unit)
            names() shouldBe listOf("Milk")
            m.state().name shouldBe ""
        }

    // trace: M2-338 ITEM-02.1
    @Test
    fun aSaveThatAnswersLeavesASheetOpenedSinceOpen() =
        runTest {
            val milk = item("1", "Milk")
            fake.seed(list(), listOf(milk))
            val gate = CompletableDeferred<Unit>()
            val held =
                object : Items by fake {
                    override suspend fun save(
                        listId: String,
                        opened: ListItem,
                        fields: ItemFields,
                        have: Boolean,
                    ): ItemSave = gate.await().let { fake.save(listId, opened, fields, have) }
                }
            val m = ItemSheetViewModel(held, { NOW_2026 }, SavedStateHandle())
            m.openEdit("l1", ListKind.PLAIN, milk, listOf(milk))
            m.setName("Oat milk")
            m.save()
            m.close()
            m.openAdd("l1", ListKind.PLAIN, emptyList())
            m.setName("Bread")
            gate.complete(Unit)
            names() shouldBe listOf("Oat milk")
            m.state().target shouldBe ItemSheetTarget.Add("l1", ListKind.PLAIN)
            m.state().name shouldBe "Bread"
        }

    /** A model whose add answers when [gate] completes, with the add sheet of list l1 open. */
    private fun heldBack(
        gate: CompletableDeferred<Unit>,
        kind: ListKind = ListKind.COLLECTION,
    ) = ItemSheetViewModel(gated(gate), { NOW_2026 }, SavedStateHandle()).apply { openAdd("l1", kind, emptyList()) }

    private fun ItemSheetViewModel.typed() = state().let { listOf(it.name, it.releaseYear, it.reReleaseYear) }

    private fun ItemSheetViewModel.type(
        name: String,
        releaseYear: String,
        reReleaseYear: String,
    ) {
        setName(name)
        setReleaseYear(releaseYear)
        setReReleaseYear(reReleaseYear)
    }

    // trace: M2-338 ITEM-01.8 ITEM-01.10
    @Test
    fun aNameTypedWhileTheAddIsOnItsWayIsKeptAndTheRestIsEmptied() =
        runTest {
            fake.seed(list(ListKind.COLLECTION))
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate)
            m.type("Alien", "1979", "2003")
            m.setHave(true)
            m.add()
            m.setName("Aliens")
            gate.complete(Unit)
            names() shouldBe listOf("Alien")
            m.typed() shouldBe listOf("Aliens", "", "")
            m.state().have shouldBe false
            m.state().addedName shouldBe "Alien"
            m.state().addedCount shouldBe 1
            m.state().duplicateHint shouldBe false
        }

    // trace: M2-338 ITEM-01.8 ITEM-01.10
    @Test
    fun yearsAndTheHaveBoxChangedWhileTheAddIsOnItsWayAreKept() =
        runTest {
            fake.seed(list(ListKind.COLLECTION))
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate)
            m.type("Alien", "1979", "2003")
            m.add()
            m.setReleaseYear("1986")
            m.setReReleaseYear("2010")
            m.setHave(true)
            gate.complete(Unit)
            m.typed() shouldBe listOf("", "1986", "2010")
            m.state().have shouldBe true
        }

    // trace: M2-338 ITEM-01.8
    @Test
    fun anAddThatAnswersLeavesAnotherItemsSheetAsItIs() =
        runTest {
            fake.seed(list())
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate, ListKind.PLAIN)
            m.setName("Milk")
            m.add()
            m.close()
            m.openEdit("l1", ListKind.PLAIN, item("2", "Bread", have = true), emptyList())
            val opened = m.state()
            gate.complete(Unit)
            names() shouldBe listOf("Milk")
            m.state() shouldBe opened
        }

    // trace: M2-338 ITEM-01.8
    @Test
    fun anAddThatAnswersLeavesALaterAddSheetAsItIsAlsoWithTheSameText() =
        runTest {
            fake.seed(list())
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate, ListKind.PLAIN)
            m.setName("Milk")
            m.add()
            m.close()
            m.openAdd("l1", ListKind.PLAIN, emptyList())
            m.setName("Milk")
            gate.complete(Unit)
            m.state().name shouldBe "Milk"
            m.state().addedName shouldBe null
            m.state().addedCount shouldBe 0
        }

    // trace: M2-338 ITEM-01.8
    @Test
    fun aFullListAnswerIsNotShownOnALaterSheet() =
        runTest {
            fake.seed(list(count = 2_000), List(2_000) { item("i$it", "n$it") })
            val gate = CompletableDeferred<Unit>()
            val m = heldBack(gate, ListKind.PLAIN)
            m.setName("One more")
            m.add()
            m.close()
            m.openAdd("l2", ListKind.PLAIN, emptyList())
            gate.complete(Unit)
            m.state().listFull shouldBe false
        }

    // trace: M2-372 SYNC-01.5
    @Test
    fun anAddThePhoneHasNoRoomForLeavesASheetOpenedSinceAsItIs() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val m = ItemSheetViewModel(full(gate), { NOW_2026 }, SavedStateHandle())
            m.openAdd("l1", ListKind.PLAIN, emptyList())
            m.setName("Milk")
            m.add()
            m.close()
            m.openEdit("l1", ListKind.PLAIN, item("2", "Bread"), emptyList())
            m.setName("Rye bread")
            val typed = m.state()
            gate.complete(Unit)
            m.state() shouldBe typed
        }
}
