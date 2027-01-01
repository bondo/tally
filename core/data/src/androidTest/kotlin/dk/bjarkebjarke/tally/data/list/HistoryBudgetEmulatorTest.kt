package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.account.FirestoreAccountLists
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant

// trace: M3-12.1.2 ITEM-06.10
// trace: M3-12.1.2.1 ITEM-06.10
// trace: M3-12.1.2.2 ITEM-06.10
// trace: M3-13.3 AUTH-04.5
// trace: M3-13.3.1 AUTH-04.5

/**
 * The daily budget of a list's history (M3.md H16) on the emulators (`ui` job) with the project's rules. What is left
 * is read past them. The emulator has no limit of its own, so a page without an answer has a held entry.
 */
@RunWith(AndroidJUnit4::class)
class HistoryBudgetEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val steps = mutableListOf<PassStep>()
    private var atStep: (PassStep) -> Unit = {}
    private val after: suspend (PassStep) -> Unit = { atStep(it.also(steps::add)) }
    private var now = Instant.parse("2027-01-15T20:00:00Z")
    private lateinit var lists: FirestoreLists
    private lateinit var account: FirestoreAccountLists

    private val store =
        object : DeletedEntriesStore {
            var saved: DeletedEntries? = null

            override suspend fun read() = saved

            override suspend fun save(deleted: DeletedEntries) {
                saved = deleted
            }
        }

    @Before
    fun setUp() {
        on.setUp()
        newProcess()
    }

    @After
    fun tearDown() = on.tearDown()

    /** What is on the phone stays; what the session holds in memory, such as the count, is new. */
    private fun newProcess(answerIn: Duration = Duration.ofSeconds(30)) {
        val app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        on.session = on.sessions.session(app, budget = HistoryBudget(store, answerIn) { now })
        lists = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), afterStep = after)
        account = FirestoreAccountLists(on.session, on.auth, { _, _ -> }, after)
    }

    private fun used(entries: Int) {
        store.saved = DeletedEntries(HistoryBudget.dayOf(now), entries)
        newProcess()
    }

    private fun tomorrow() {
        now += Duration.ofDays(1)
    }

    /** Ann's new list with one item and a log of [entries], flagged when [deleting]. */
    private suspend fun newList(
        entries: Int,
        deleting: Boolean = true,
    ): String {
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        FirestoreItems(on.session, on.auth).add(id, ItemFields("Milk"))
        assertTrue(on.session.awaitPendingWrites())
        val list = on.session.firestore().document("lists/$id")
        val stamp = FieldValue.serverTimestamp()
        list.update("historyFrom", stamp, "updatedAt", stamp).await()
        val at = checkNotNull(on.read("lists/$id").getTimestamp("createdAt")).toDate()
        EmulatorRest.seedFields("lists/$id/history/$LOG", mapOf("uid" to null, "since" to at, "until" to at))
        repeat(entries) { EmulatorRest.seedFields(entry(id, it), mapOf("item" to "milk", "at" to at)) }
        if (deleting) list.update("deleting", true, "updatedAt", stamp).await()
        return id
    }

    private fun entry(
        listId: String,
        number: Int,
    ) = "lists/$listId/history/$LOG/changes/" + "$number".padStart(20, '0')

    private fun entries(listId: String) = EmulatorAdminReads.ids("lists/$listId/history/$LOG/changes").size

    private fun items(listId: String) = EmulatorAdminReads.ids("lists/$listId/items").size

    private fun assertGone(vararg ids: String) =
        ids.forEach {
            assertEquals(0, items(it) + entries(it) + EmulatorAdminReads.ids("lists/$it/history").size)
            assertFalse(EmulatorAdminReads.exists("lists/$it"))
        }

    private fun finished(vararg ids: String) =
        FinishedDeletes(ids.associateWith { ListDeletion.Deleted }, answered = true)

    private fun left(vararg ids: String) = FinishedDeletes(ids.associateWith { ListDeletion.Left }, answered = true)

    private fun waiting(vararg ids: String) = left(*ids).copy(waiting = ids.toSet())

    @Test
    fun listsOverTheDaysBudgetStopAlsoInANewProcessAndGoOnTheNextDay() =
        on.emulatorTest {
            on.signIn("Ann")
            val (a, b) = listOf(newList(entries = 16), newList(entries = 17))
            used(1_985)

            assertEquals(waiting(a, b), lists.finishDeletes())
            assertEquals(33 - 15, entries(a) + entries(b)) // ten and five of the list that came first
            assertEquals(0, items(a) + items(b)) // the items do not count
            assertEquals(DeletedEntries(HistoryBudget.dayOf(now), 2_000), store.saved)
            newProcess()
            val c = newList(entries = 1, deleting = false)
            assertEquals(ListDeletion.Left, lists.delete(c))
            assertEquals(waiting(a, b, c), lists.finishDeletes())
            assertEquals(33 - 15 + 1, entries(a) + entries(b) + entries(c))

            tomorrow()
            assertEquals(finished(a, b, c), lists.finishDeletes())
            assertGone(a, b, c)
            assertEquals(DeletedEntries(HistoryBudget.dayOf(now), 19), store.saved)
        }

    @Test
    fun aPageWithoutAnAnswerEndsTheDayAndNothingMoreIsSent() =
        on.emulatorTest {
            newProcess(SHORT)
            val ann = on.signIn("Ann")
            val home = on.member(on.households.create("Home")) // no list is shared in it
            val (first, second) = listOf(newList(entries = 25), newList(entries = 25)).sorted() // as the query has them
            steps.clear()
            HeldDocument(entry(first, 0)).use {
                assertEquals(waiting(first, second), lists.finishDeletes())
                assertFalse(withTimeout(10_000) { account.anonymiseOwnItems(ann, home) }) // nor does this wait for it
            }
            assertEquals(listOf(PassStep.READ, PassStep.PAGE), steps) // of the first list
            assertTrue(on.session.awaitPendingWrites()) // the page is answered in the end
            for (again in listOf(false, true)) {
                if (again) newProcess()
                assertEquals(listOf(15, 25, 1), listOf(entries(first), entries(second), items(second)))
                assertEquals(waiting(first, second), lists.finishDeletes())
            }

            tomorrow()
            assertEquals(finished(first, second), lists.finishDeletes())
            assertGone(first, second)
        }

    @Test
    fun anUnansweredWordThatTheHistoryIsGoneEndsTheDayToo() =
        on.emulatorTest {
            newProcess(SHORT)
            on.signIn("Ann")
            val id = newList(entries = 1)
            var held: HeldDocument? = null
            atStep = { if (it == PassStep.LOG) held = HeldDocument("lists/$id") }
            assertEquals(waiting(id), lists.finishDeletes())
            checkNotNull(held).close()
            assertTrue(EmulatorAdminReads.exists("lists/$id"))
            tomorrow()
            assertEquals(finished(id), lists.finishDeletes())
            assertGone(id)
        }

    @Test
    fun anAccountDeletionHasALargerBudgetAndWaitsForItsListsTheNextDay() =
        on.emulatorTest {
            newProcess(SHORT)
            val ann = on.signIn("Ann")
            val id = newList(entries = 22, deleting = false)
            HeldDocument(entry(id, 0)).use {
                assertEquals(OwnLists.Waiting, account.deleteOwnLists(ann))
                steps.clear()
                newProcess() // in which a wait would take 30 seconds
                // it does not wait for the page
                assertEquals(OwnLists.Waiting, withTimeout(10_000) { account.deleteOwnLists(ann) })
            }
            assertEquals(emptyList<PassStep>(), steps) // nothing is sent on a day that is over
            assertTrue(on.session.awaitPendingWrites())

            tomorrow()
            used(4_995)
            assertEquals(OwnLists.Waiting, account.deleteOwnLists(ann))
            assertEquals(7, entries(id))

            tomorrow()
            used(2_000)
            assertEquals(waiting(id), lists.finishDeletes()) // as it is not for an account
            val unflagged = newList(entries = 1, deleting = false)
            assertEquals(OwnLists.Gone, account.deleteOwnLists(ann))
            assertGone(id, unflagged)
        }

    /** The lists go in the order of their ids. */
    @Test
    fun anAccountDeletionWaitsAlsoWhenOnlyOneOfItsListsDoes() =
        on.emulatorTest {
            newProcess(SHORT)
            val ann = on.signIn("Ann")
            val (first, second) = List(2) { newList(entries = 7, deleting = false) }.sorted()
            HeldDocument(entry(first, 0)).use { assertEquals(OwnLists.Waiting, account.deleteOwnLists(ann)) }
            assertTrue(on.session.awaitPendingWrites())
            // The page ended the day before the second list's turn; its flag went before the page: no phone shows it.
            assertEquals(listOf(true, true), listOf(first, second).map { on.read("lists/$it").getBoolean("deleting") })
            assertEquals(1, items(second))
            assertEquals(7, entries(second))

            tomorrow()
            used(4_995)
            assertEquals(OwnLists.Waiting, account.deleteOwnLists(ann))
            assertGone(first)
            assertEquals(true, on.read("lists/$second").getBoolean("deleting"))
            assertEquals(2, entries(second))

            tomorrow()
            newProcess()
            assertEquals(OwnLists.Gone, account.deleteOwnLists(ann))
            assertGone(second)
        }

    @Test
    fun anAccountDeletionOnADayThatIsOverFlagsNoList() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val id = newList(entries = 1, deleting = false)
            on.session.historyBudget.end()
            assertEquals(OwnLists.Waiting, account.deleteOwnLists(ann))
            assertEquals(emptyList<PassStep>(), steps)
            assertEquals(null, on.read("lists/$id").getBoolean("deleting"))
        }

    /** The rules deny the flag of the list that fails: its `itemCount` is no number. */
    @Test
    fun anAccountDeletionWithAListThatFailedBesideOneThatWaitsHasFailed() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val (denied, waits) = List(2) { newList(entries = 1, deleting = false) }
            FirebaseEmulator.loadAllowAllRules()
            try {
                on.session
                    .firestore()
                    .document("lists/$denied")
                    .update("itemCount", "x")
                    .await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            used(5_000)
            assertEquals(OwnLists.Left, account.deleteOwnLists(ann))
            assertEquals(listOf(null, true), listOf(denied, waits).map { on.read("lists/$it").getBoolean("deleting") })
            assertEquals(1, entries(waits))
        }

    /** The day is not over: a change of the phone is held, as on a slow link. */
    @Test
    fun onAnOrdinaryDayAnAccountDeletionWaitsForAQueuedWriteNoLongerThanAPageMayTake() =
        on.emulatorTest {
            newProcess(SHORT)
            val ann = on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val id = newList(entries = 1, deleting = false)
            steps.clear()
            HeldDocument("lists/$id").use {
                assertEquals(ListRename.Renamed, lists.rename(id, "Series"))
                assertFalse(withTimeout(10_000) { account.anonymiseOwnItems(ann, home) })
                assertEquals(OwnLists.Left, withTimeout(10_000) { account.deleteOwnLists(ann) })
            }
            assertEquals(emptyList<PassStep>(), steps)
            assertFalse(on.session.historyBudget.over())
            assertTrue(on.session.awaitPendingWrites())
            assertEquals("Series", on.read("lists/$id").getString("name")) // the change was still sent
            newProcess()
            assertTrue(account.anonymiseOwnItems(ann, home))
            assertEquals(OwnLists.Gone, account.deleteOwnLists(ann))
            assertGone(id)
        }

    @Test
    fun aSignOutDuringAPageDoesNotEndTheDayForWhoSignsInNext() =
        on.emulatorTest {
            newProcess(SHORT)
            on.signIn("Ann")
            val id = newList(entries = 1)
            HeldDocument(entry(id, 0)).use {
                val run = async { lists.finishDeletes() }
                while (store.saved == null) delay(20) // it counts just before the page is sent
                delay(200)
                on.session.clear()
                assertEquals(left(id), run.await()) // not for a later day
            }
            assertFalse(on.session.historyBudget.over())
        }

    private companion object {
        val SHORT: Duration = Duration.ofSeconds(2)
        const val LOG = "closedLog00000000000"
    }
}
