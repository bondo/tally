package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.RefusedStep
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import dk.bjarkebjarke.tally.domain.list.kept
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-02.1
// trace: M3-04
// trace: M3-04.2.1 ITEM-06.3 ITEM-06.6 ITEM-07.3
// trace: M3-26 ITEM-06.3
// trace: M3-28 ITEM-06.3
// trace: M3-28.1 ITEM-06.3

/**
 * Undo and Redo beside a second phone, against the Auth and Firestore emulators (`ui` job) with the project's rules
 * (M3-04.2.1): Ann on the test's app and Bob on a [SecondPhone], both in one household, with Ann's list open on both.
 * Ann undoes only what Bob did not change since (M3.md H4), also what she did before she shared the list (H10), and
 * after each test both phones show the same and the list's counts equal a recount (#207). Not tested, a limit of step
 * 1: the Undo of an older step of Ann's on what Bob changed, when she wrote the item again before she saw that.
 */
@RunWith(AndroidJUnit4::class)
class ItemStepsTwoPhonesEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private var second: SecondPhone? = null
    private val phone2 get() = second ?: SecondPhone(on).also { second = it }
    private val ann by lazy { Phone(on.session, on.auth) }
    private val bob by lazy { Phone(phone2.session, phone2.auth) }
    private var listId = ""

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        second?.tearDown()
        on.tearDown()
    }

    /** A phone with the list [open]. Its films are told apart by name. */
    private inner class Phone(
        private val session: FirestoreSession,
        auth: FirebaseAuth,
    ) {
        private val items = FirestoreItems(session, auth) { 2026 }
        private val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        private val db get() = session.firestore()

        /** What this phone was told of, in order. */
        val told = MutableStateFlow<List<ItemDenial>>(emptyList())

        suspend fun open() =
            coroutineScope {
                launch { items.denials.collect { denial -> told.update { it + denial } } }
                items.open(listId).collect(shown)
            }

        private suspend fun until(test: (OpenList.Open) -> Boolean) =
            withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && test(it) } as OpenList.Open }

        suspend fun sees(vararg films: ItemValues) =
            until { open -> open.items.size == films.size && open.items.map { it.kept(null) }.toSet() == films.toSet() }

        private suspend fun film(name: String) =
            until { open -> open.items.any { it.name == name } }.items.first { it.name == name }

        suspend fun add(name: String) = assertTrue(items.add(listId, ItemFields(name, 1984)) is ItemAdd.Added)

        suspend fun edit(
            name: String,
            to: ItemFields,
        ) = film(name).let { assertEquals(ItemSave.Saved, items.save(listId, it, to, it.have)) }

        suspend fun tick(
            name: String,
            have: Boolean = true,
        ) = assertEquals(ItemTick.Queued, items.setHave(listId, film(name).id, have))

        suspend fun remove(name: String) = assertTrue(items.delete(listId, film(name).id) is ItemDelete.Deleted)

        suspend fun undo() = items.steps.undo(listId)

        suspend fun redo() = items.steps.redo(listId)

        fun leave() = items.steps.close(listId)

        suspend fun offered() = items.steps.offered(listId).first()

        suspend fun offline() {
            db.disableNetwork().await()
        }

        /** Online, till the server answered every write of this phone. */
        suspend fun sent() {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
        }
    }

    /** [block] with Ann's private list open on her phone, with "Dune", which she added before she opened it. */
    private fun onAnnsList(block: suspend CoroutineScope.() -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
            on.signIn("Bob")
            on.member(on.households.join(code))
            on.signIn("Ann")
            phone2.signIn("Bob")
            listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            ann.add("Dune")
            ann.sent()
            launch { ann.open() }
            ann.sees(film("Dune"))
            block()
            coroutineContext.cancelChildren()
        }

    /** Ann shares the list, and Bob opens it. */
    private suspend fun CoroutineScope.share() {
        ann.sent()
        assertEquals(ListSharing.Done, lists.share(listId))
        launch { bob.open() }
    }

    private fun onTwoPhones(block: suspend CoroutineScope.() -> Unit) =
        onAnnsList {
            share()
            bob.sees(film("Dune"))
            block()
        }

    /** Every write is sent, and both phones and the server's counts have [films]. */
    private suspend fun both(vararg films: ItemValues) {
        listOf(ann, bob).onEach { it.sent() }.forEach { it.sees(*films) }
        on.assertCountsEqualARecount(listId, films.size.toLong(), films.count { it.have }.toLong())
    }

    private fun film(
        name: String,
        year: Int = 1984,
        have: Boolean = false,
    ) = ItemValues(ItemFields(name, year), have, null)

    @Test
    fun hisTickStaysWhenMyRenameGoesBack() = renamedThenTicked(offline = false)

    @Test
    fun hisTickAndYearStayWhenMyRenameGoesBackOfflineBeforeISawThem() = renamedThenTicked(offline = true)

    /** M3.md H4 (a). [offline]: Bob sets the year too, and my Undo must not write the one my phone still shows. */
    private fun renamedThenTicked(offline: Boolean) =
        onTwoPhones {
            ann.edit("Dune", ItemFields("Arrakis", 1984))
            bob.sees(film("Arrakis"))
            ann.sent()
            if (offline) ann.offline()
            bob.tick("Arrakis")
            if (offline) bob.edit("Arrakis", ItemFields("Arrakis", 2021))
            bob.sent()
            ann.sees(film("Arrakis", have = !offline))
            assertEquals("Arrakis", (ann.undo() as ItemStep.Done).name)
            ann.sees(film("Dune", have = !offline))
            both(film("Dune", if (offline) 2021 else 1984, have = true))
        }

    @Test // M3.md H4 (b)
    fun hisTickStaysThoughITickedBeforeHeTookThatOffAndPutItOn() =
        onTwoPhones {
            ann.tick("Dune")
            for (have in listOf(false, true)) {
                bob.sees(film("Dune", have = !have))
                bob.tick("Dune", have)
                ann.sees(film("Dune", have = have))
            }
            ann.edit("Dune", ItemFields("Arrakis", 1984))
            assertTrue(ann.undo() is ItemStep.Done)
            assertEquals(ItemStep.ChangedSince("Dune"), ann.undo())
            assertEquals(ItemStep.Nothing, ann.undo())
            both(film("Dune", have = true))
        }

    @Test
    fun aStepHeChangedSinceIsPassedOverByTheTapThatTakesTheOneBeforeBack() =
        onTwoPhones {
            ann.tick("Dune")
            ann.edit("Dune", ItemFields("Arrakis", 1984))
            bob.sees(film("Arrakis", have = true))
            bob.edit("Arrakis", ItemFields("Dune: Part One", 1984))
            ann.sees(film("Dune: Part One", have = true))
            val untick = ItemStep.Done(HistoryChange.SetHave(false), "Dune: Part One")
            assertEquals(ItemStep.Skipped(1, untick), ann.undo())
            both(film("Dune: Part One"))
        }

    @Test
    fun hisNameStaysWhenTheYearOfTheSameEditGoesBack() =
        onTwoPhones {
            ann.edit("Dune", ItemFields("Arrakis", 2021))
            bob.sees(film("Arrakis", 2021))
            bob.edit("Arrakis", ItemFields("Dune: Part One", 2021))
            ann.sees(film("Dune: Part One", 2021))
            assertTrue(ann.undo() is ItemStep.Done)
            both(film("Dune: Part One", 1984))
        }

    @Test
    fun hisChangeOfAnotherItemLeavesMyRedoAndANewOneOfMineEndsIt() =
        onTwoPhones {
            ann.edit("Dune", ItemFields("Arrakis", 1984))
            assertTrue(ann.undo() is ItemStep.Done)
            ann.sent()
            bob.add("Alien")
            bob.tick("Alien")
            ann.sees(film("Dune"), film("Alien", have = true))
            assertEquals(StepsOffered(redo = true), ann.offered())
            assertTrue(ann.redo() is ItemStep.Done)
            both(film("Arrakis"), film("Alien", have = true))
            assertTrue(ann.undo() is ItemStep.Done)
            ann.tick("Alien", have = false)
            assertEquals(StepsOffered(undo = true), ann.offered())
            assertEquals(ItemStep.Nothing, ann.redo())
            both(film("Dune"), film("Alien"))
        }

    @Test // M3.md H10: Undo sends it at once, with no question first
    fun whatIDidBeforeTheShareIsMineToUndoAndComesBackForHimToo() =
        onAnnsList {
            ann.edit("Dune", ItemFields("Arrakis", 1984))
            ann.tick("Arrakis")
            ann.remove("Arrakis")
            share()
            bob.sees()
            assertEquals(ItemStep.Nothing, bob.undo()) // none of it is his
            assertEquals("Arrakis", (ann.undo() as ItemStep.Done).name)
            both(film("Arrakis", have = true))
            bob.edit("Arrakis", ItemFields("Dune: Part One", 1984))
            ann.sees(film("Dune: Part One", have = true))
            assertTrue(ann.undo() is ItemStep.Done) // the tick
            assertEquals(ItemStep.ChangedSince("Dune: Part One"), ann.undo())
            both(film("Dune: Part One"))
        }

    @Test // U-01 of code review 4: Alien was gone for both, and nothing said so
    fun whatHeTickedUnseenStaysWhenIUndoMyAdd() =
        refusedStep(redo = false) {
            ann.tick("Dune")
            ann.add("Alien")
        }

    @Test
    fun whatHeTickedUnseenStaysWhenIRedoMyRemoval() =
        refusedStep(redo = true) {
            ann.add("Alien")
            ann.tick("Dune")
            ann.remove("Alien")
            assertTrue(ann.undo() is ItemStep.Done)
        }

    @Test
    fun whatHeTickedUnseenStaysAlsoWhenILeftTheListAfterMyUndo() =
        refusedStep(redo = false, leaves = true) {
            ann.tick("Dune")
            ann.add("Alien")
        }

    /** M3.md H4, Refused: after [mine] Ann is offline, Bob ticks "Alien", and her Undo or [redo] removes it. */
    private fun refusedStep(
        redo: Boolean,
        leaves: Boolean = false,
        mine: suspend () -> Unit,
    ) = onTwoPhones {
        mine()
        both(film("Dune", have = true), film("Alien", 1984))
        ann.offline()
        bob.tick("Alien")
        bob.sent()
        assertTrue((if (redo) ann.redo() else ann.undo()) is ItemStep.Done)
        ann.sees(film("Dune", have = true))
        if (leaves) ann.leave()
        ann.sent()
        withTimeout(WAIT_MS) { ann.told.first { it.isNotEmpty() } }
        both(film("Dune", have = true), film("Alien", have = true))
        if (!leaves) {
            assertTrue(ann.undo() is ItemStep.Done) // the change before: the tick of Dune
            both(film("Dune"), film("Alien", have = true))
        }
        val steps = ann.told.value.map { it.kind to it.step }
        assertEquals(listOf(DeniedWrite.Stale to RefusedStep("Alien", redo)), steps)
        assertEquals(emptyList<ItemDenial>(), bob.told.value)
    }

    @Test
    fun myOwnRemovalIsSentAgainOverHisTickAlsoWhenIUndidAnotherChangeSince() =
        onTwoPhones {
            ann.add("Alien")
            both(film("Dune"), film("Alien"))
            ann.offline()
            bob.tick("Alien")
            bob.sent()
            ann.remove("Alien")
            ann.tick("Dune")
            assertTrue(ann.undo() is ItemStep.Done)
            ann.sent()
            bob.sees(film("Dune"))
            both(film("Dune"))
            assertEquals(emptyList<ItemDenial>(), ann.told.value)
        }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
