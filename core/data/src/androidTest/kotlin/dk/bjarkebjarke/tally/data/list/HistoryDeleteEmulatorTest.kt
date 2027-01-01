package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.account.FirestoreAccountLists
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.list.PassStep.CLEARED
import dk.bjarkebjarke.tally.data.list.PassStep.FLAG
import dk.bjarkebjarke.tally.data.list.PassStep.LOG
import dk.bjarkebjarke.tally.data.list.PassStep.PAGE
import dk.bjarkebjarke.tally.data.list.PassStep.READ
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-12.1.3 ITEM-06.10

/**
 * A list's delete and its history (M3.md H11, H13, H15) on the emulators (`ui` job) with the project's rules: a deleted
 * list takes its history along, what is older than the share only by its creator, and one without is deleted as before.
 * No app writes a history yet (M3-15.1), so the logs are seeded past the rules, and what is left is read past them.
 * [steps] records the pass's [PassStep]s; [atStep] runs there, and a [ProcessEnd] thrown there ends the process.
 */
@RunWith(AndroidJUnit4::class)
class HistoryDeleteEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val steps = mutableListOf<PassStep>()
    private var atStep: suspend (PassStep) -> Unit = {}
    private val after: suspend (PassStep) -> Unit = { atStep(it.also(steps::add)) }
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), afterStep = after)
    }
    private var phone: SecondPhone? = null
    private val db get() = on.session.firestore()
    private val uid = mutableMapOf<String, String>()
    private lateinit var home: String

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        phone?.tearDown()
        on.tearDown()
    }

    /** Ann's household Home with Bob in it; Ann is signed in at the end. */
    private suspend fun homeWithBob() {
        signIn("Ann")
        home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        signIn("Bob")
        assertEquals(Membership.Member(home), on.households.join(code))
        signIn("Ann")
    }

    private suspend fun signIn(name: String) {
        uid[name] = on.signIn(name)
    }

    /** Ann's new list with one item, on the server, and with a history when [logged]. */
    private suspend fun newList(logged: Boolean = true): String {
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        FirestoreItems(on.session, on.auth).add(id, ItemFields("Milk"))
        assertTrue(on.session.awaitPendingWrites())
        val now = FieldValue.serverTimestamp()
        if (logged) db.document("lists/$id").update("historyFrom", now, "updatedAt", now).await()
        return id
    }

    private suspend fun time(
        listId: String,
        field: String,
    ) = checkNotNull(on.read("lists/$listId").getTimestamp(field))

    /** [entries] changes in the log [log] of [listId], all at [since] itself: of [name], or closed when null. */
    private fun seedLog(
        listId: String,
        log: String,
        name: String?,
        since: Timestamp,
        entries: Int,
    ) {
        val at = since.toDate()
        val closed = if (name == null) mapOf("until" to at) else emptyMap()
        EmulatorRest.seedFields(logPath(listId, log), mapOf("uid" to name?.let(uid::getValue), "since" to at) + closed)
        seedEntries(listId, log, since, entries)
    }

    private fun seedEntries(
        listId: String,
        log: String,
        since: Timestamp,
        entries: Int,
    ) = repeat(entries) {
        val at = since.toDate()
        val id = "${since.toDate().time}".padEnd(17, 'x') + "$it".padStart(3, '0')
        EmulatorRest.seedFields("${logPath(listId, log)}/changes/$id", mapOf("item" to "milk", "at" to at))
    }

    private fun logPath(
        listId: String,
        log: String,
    ) = "lists/$listId/history/$log"

    /** Whether [listId] is on the server, its items, its logs' documents, and the entries of each log of the test. */
    private fun left(listId: String) =
        listOf(
            EmulatorAdminReads.exists("lists/$listId"),
            EmulatorAdminReads.ids("lists/$listId/items").size,
            EmulatorAdminReads.ids("lists/$listId/history").toSet(),
        ) + LOGS.map { EmulatorAdminReads.ids("${logPath(listId, it)}/changes").size }

    private fun assertGone(listId: String) =
        assertEquals(listOf(false, 0, emptySet<String>()) + LOGS.map { 0 }, left(listId))

    private fun finished(vararg ids: String) =
        FinishedDeletes(ids.associateWith { ListDeletion.Deleted }, answered = true)

    @Test
    fun theCreatorDeletesEveryLogAfterTheItemsTenEntriesAPageAndTheListLast() =
        on.emulatorTest {
            homeWithBob()
            uid["Zoe"] = "zoe" // still open, of someone who has left
            val id = newList()
            val since = time(id, "createdAt")
            seedLog(id, ANNS, "Ann", since, 12)
            seedLog(id, ZOES, "Zoe", since, 10)
            seedLog(id, CLOSED, null, since, 0)
            assertEquals(ListSharing.Done, lists.share(id)) // what is older than the share goes too
            val left = mutableListOf<Int>()
            atStep = { if (it == LOG) left += EmulatorAdminReads.ids("${logPath(id, ANNS)}/changes").size }

            assertEquals(ListDeletion.Deleted, lists.delete(id))

            // two pages of Ann's, the closed one's document, and of Zoe's a full page and one with only its document
            assertEquals(listOf(FLAG, READ, PAGE) + List(5) { LOG } + CLEARED, steps)
            assertEquals(listOf(2, 0, 0, 0, 0), left)
            assertGone(id)
        }

    @Test
    fun aDeleteEndedAfterAnyOfItsStepsIsFinishedAtTheNextStart() =
        on.emulatorTest {
            signIn("Ann")
            val ends = listOf(FLAG to 1, READ to 1, PAGE to 1, LOG to 1, LOG to 2, LOG to 3, CLEARED to 1)
            for ((step, times) in ends) {
                val id = newList()
                val since = time(id, "createdAt")
                seedLog(id, ANNS, "Ann", since, 12)
                seedLog(id, CLOSED, null, since, 3)
                steps.clear()
                atStep = { if (it == step && steps.count { s -> s == step } == times) throw ProcessEnd() }
                val end = runCatching { lists.delete(id) }.exceptionOrNull()
                assertTrue("$step $times: $end", end is ProcessEnd)
                atStep = {}
                assertEquals("$step $times", true, left(id).first())

                assertEquals("$step $times", finished(id), lists.finishDeletes())

                assertGone(id)
            }
        }

    @Test
    fun aMemberLeavesWhatIsOlderThanTheShareAndTheCreatorFinishesAtTheNextStart() =
        on.emulatorTest {
            homeWithBob()
            val id = newList()
            val since = time(id, "createdAt")
            seedLog(id, ANNS, "Ann", since, 2)
            seedLog(id, CLOSED, null, since, 3)
            assertEquals(ListSharing.Done, lists.share(id))
            val shared = time(id, "historyFrom")
            assertTrue(shared > since)
            seedEntries(id, ANNS, shared, 6)
            seedLog(id, BOBS, "Bob", shared, 7)
            signIn("Bob")
            openOnThisPhone(id)

            // nothing is left for Bob to do, and the list is hidden till Ann's app has done the rest
            assertEquals(ListDeletion.Deleted, lists.delete(id))

            assertEquals(0, steps.count { it == CLEARED })
            assertEquals(listOf(true, 0, setOf(ANNS, CLOSED), 2, 0, 3, 0), left(id))
            assertEquals(finished(id), lists.finishDeletes())
            assertTrue(lists.finishDeletes().complete)
            // his account deletion does not wait for Ann
            val account = FirestoreAccountLists(on.session, on.auth, { _, _ -> }, after)
            assertTrue(account.anonymiseOwnItems(uid.getValue("Bob"), home))
            assertEquals(listOf(true, 0, setOf(ANNS, CLOSED), 2, 0, 3, 0), left(id))

            signIn("Ann")
            assertEquals(finished(id), lists.finishDeletes())

            assertGone(id)
        }

    /** Its history began after the share, so nothing in it is the creator's alone. */
    @Test
    fun aMemberDeletesAListWholeWhoseHistoryBeganAfterTheShareFiveEntriesAPage() =
        on.emulatorTest {
            homeWithBob()
            val id = newList(logged = false)
            assertEquals(ListSharing.Done, lists.share(id))
            val now = FieldValue.serverTimestamp()
            db.document("lists/$id").update("historyFrom", now, "updatedAt", now).await()
            seedLog(id, ANNS, "Ann", time(id, "historyFrom"), 6)
            signIn("Bob")
            openOnThisPhone(id)

            assertEquals(ListDeletion.Deleted, lists.delete(id))

            assertEquals(listOf(FLAG, READ, PAGE, LOG, LOG, CLEARED), steps)
            assertGone(id)
        }

    // trace: M3-12.1.3.1 ITEM-06.10
    @Test
    fun twoPhonesFinishOneListAndNothingIsLeft() =
        on.emulatorTest {
            signIn("Ann")
            val other = SecondPhone(on).also { phone = it }
            other.signIn("Ann")
            val membership = FirestoreCurrentMembership(other.session, other.auth)
            val theirs = FirestoreLists(other.session, other.auth, membership)
            for ((at, times) in listOf(READ to 1, LOG to 1, LOG to 3, CLEARED to 1)) { // the third is the last page
                val id = newList()
                val since = time(id, "createdAt")
                seedLog(id, ANNS, "Ann", since, 12)
                seedLog(id, CLOSED, null, since, 3)
                steps.clear()
                // the other phone finishes the whole list while this one is between two steps
                atStep = {
                    if (it == at && steps.count { s -> s == at } == times) {
                        assertEquals("$at $times", finished(id), theirs.finishDeletes())
                    }
                }

                assertEquals("$at $times", ListDeletion.Deleted, lists.delete(id))

                assertEquals("$at $times", 1, steps.count { it == READ }) // the list is gone: no retry
                assertGone(id)
            }
        }

    // trace: M3-12.1.3.1 ITEM-06.10

    /** The rules deny the write on a list that is gone, unless it goes just after they looked: then it is NOT_FOUND. */
    @Test
    fun aListThatGoesJustBeforeItsHistoryIsSaidToBeGoneIsDeleted() =
        on.emulatorTest {
            signIn("Ann")
            val id = newList()
            seedLog(id, ANNS, "Ann", time(id, "createdAt"), 1)
            atStep = {
                if (it == LOG) {
                    on.deleteAsTheResume(id)
                    FirebaseEmulator.loadAllowAllRules()
                }
            }
            try {
                assertEquals(ListDeletion.Deleted, lists.delete(id))
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            assertEquals(listOf(FLAG, READ, PAGE, LOG), steps)
            assertGone(id)
        }

    // trace: M3-12.1.3.1 ITEM-06.10

    /** A second pass beside the first (M3-12.1.1) would take the log for empty while its first page has no answer. */
    @Test
    fun aStartThatFindsTheListWhileAPageOfItsLogIsOnItsWayLeavesNoEntryBehind() =
        on.emulatorTest {
            signIn("Ann")
            val id = newList()
            seedLog(id, ANNS, "Ann", time(id, "createdAt"), 45)
            val first = "${logPath(id, ANNS)}/changes/" + EmulatorAdminReads.ids("${logPath(id, ANNS)}/changes").min()
            val real = FirestoreCurrentMembership(on.session, on.auth)
            val found = CompletableDeferred<Unit>()
            val sent = CompletableDeferred<Unit>()
            // the resume has found the list when it asks for the household, and its pass is what comes next
            val waiting =
                object : CurrentMembership {
                    override fun current() =
                        real.current().onStart {
                            found.complete(Unit)
                            sent.await()
                        }
                }
            val second = mutableListOf<PassStep>()
            val resuming = FirestoreLists(on.session, on.auth, waiting) { second += it }
            var held: HeldDocument? = null
            var resume: Deferred<FinishedDeletes>? = null
            atStep = {
                if (it == PAGE) {
                    resume = async { resuming.finishDeletes() }
                    withTimeout(WAIT_MS) { found.await() }
                    held = HeldDocument(first)
                }
            }
            val delete = async { lists.delete(id) }
            try {
                // the page is sent, and gone from the phone's copy, but has no answer while its first entry is held
                withTimeout(WAIT_MS) { while (!goneHere(first)) delay(1) }
                sent.complete(Unit)
                delay(PASS_MS)
            } finally {
                held?.close()
            }

            assertEquals(ListDeletion.Deleted, withTimeout(WAIT_MS) { delete.await() })
            assertEquals(finished(id), withTimeout(WAIT_MS) { checkNotNull(resume).await() })
            assertGone(id)
            assertEquals(emptyList<PassStep>(), second) // it waited, and then found the list gone
        }

    // trace: M3-12.1.1 LIST-04.1
    @Test
    fun aListWithoutAHistoryIsSharedAndDeletedAsBeforeAlsoByAMember() =
        on.emulatorTest {
            homeWithBob()
            val (anns, bobs) = List(2) { newList(logged = false) }
            for (id in listOf(anns, bobs)) assertEquals(ListSharing.Done, lists.share(id))

            assertEquals(ListDeletion.Deleted, lists.delete(anns))
            signIn("Bob")
            openOnThisPhone(bobs)
            assertEquals(ListDeletion.Deleted, lists.delete(bobs))

            assertEquals(List(2) { listOf(FLAG, READ, PAGE) }.flatten(), steps)
            for (id in listOf(anns, bobs)) assertGone(id)
        }

    @Test
    fun anAccountDeletionTakesTheHistoryOfTheOwnListsAlsoOfOneFlaggedBefore() =
        on.emulatorTest {
            signIn("Ann")
            val ids = List(2) { newList() }
            for (id in ids) seedLog(id, ANNS, "Ann", time(id, "createdAt"), 3)
            val now = FieldValue.serverTimestamp()
            db.document("lists/${ids.last()}").update("deleting", true, "updatedAt", now).await()
            val account = FirestoreAccountLists(on.session, on.auth, { _, _ -> }, after)

            assertEquals(OwnLists.Gone, account.deleteOwnLists(uid.getValue("Ann")))

            for (id in ids) assertGone(id)
        }

    /** As [FullPhoneDeletesEmulatorTest] for the items: a look before each read and each batch of the history. */
    @Test
    fun onAFullPhoneTheHistoryStaysUntilThereIsRoomForEachReadAndBatch() =
        on.emulatorTest {
            signIn("Ann")
            val id = newList()
            seedLog(id, ANNS, "Ann", time(id, "createdAt"), 12)
            var looks = Int.MAX_VALUE // with room, then too little by one byte
            on.sessions.freeSpace = { if (looks-- > 0) FreeSpace.LEAST else FreeSpace.LEAST - 1 }
            atStep = { if (it == LOG) looks = 0 }
            assertEquals(ListDeletion.Left, lists.delete(id))
            assertEquals(listOf(true, 0, setOf(ANNS), 2, 0, 0, 0), left(id))
            // once the pass has read the list: no room for the logs, their entries, a batch, and to say they are gone
            for ((room, entries) in listOf(0 to 2, 1 to 2, 2 to 2, 3 to 0)) {
                looks = Int.MAX_VALUE
                atStep = { if (it == READ) looks = room }
                val stopped = FinishedDeletes(mapOf(id to ListDeletion.Left), answered = true)
                assertEquals("$room", stopped, lists.finishDeletes())
                assertEquals("$room", entries, EmulatorAdminReads.ids("${logPath(id, ANNS)}/changes").size)
            }
            assertEquals(0, steps.count { it == CLEARED })
            atStep = {}
            looks = Int.MAX_VALUE
            assertEquals(finished(id), lists.finishDeletes())
            assertGone(id)
        }

    /** Whether this phone's copy knows that the document at [path] is deleted; false when it does not know it. */
    private suspend fun goneHere(path: String): Boolean =
        try {
            val copy = db.document(path).get(Source.CACHE)
            !copy.await().exists()
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    /** The list and its items into this phone's copy, as the open list's listeners do. */
    private suspend fun openOnThisPhone(listId: String) {
        on.read("lists/$listId")
        db.collection("lists/$listId/items").get(Source.SERVER).await()
    }

    /** A process that ends at a [PassStep]. */
    private class ProcessEnd : RuntimeException("the process ends here")

    private companion object {
        const val ANNS = "annsLog0000000000000"
        const val BOBS = "bobsLog0000000000000"
        const val CLOSED = "closedLog00000000000"
        const val ZOES = "zoesLog0000000000000"

        /** Long enough for a pass that does not wait to read the log and send its own page. */
        const val PASS_MS = 1_000L
        const val WAIT_MS = 10_000L
        val LOGS = listOf(ANNS, BOBS, CLOSED, ZOES)
    }
}
