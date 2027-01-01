package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.data.list.PassStep
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

// trace: M3-13 ITEM-06.12

/**
 * An account deletion takes the person out of their changes on other people's lists (M3.md H9) on the emulators (`ui`
 * job) with the project's rules: Bob, a member of Ann's household, deletes his account. No app writes a history yet
 * (M3-15.1), so the logs are seeded past the rules, and what is left is read past them. [atPage] runs before each page
 * of items, [atClose] before each close of a log, with how many came before; a [ProcessEnd] there ends the process.
 */
@RunWith(AndroidJUnit4::class)
class OwnLogsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private var closes = 0
    private var atPage: (listId: String) -> Unit = {}
    private var atClose: (Int) -> Unit = {}
    private val account by lazy {
        FirestoreAccountLists(
            on.session,
            on.auth,
            { listId, _ -> atPage(listId) },
            { if (it == PassStep.CLOSE) atClose(closes++) },
        )
    }
    private lateinit var home: String
    private lateinit var ann: String
    private lateinit var bob: String

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's household Home with Bob in it, and her list shared there with an item of Bob's; Bob is signed in. */
    private suspend fun sharedList(): String {
        ann = on.signIn("Ann")
        home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        bob = on.signIn("Bob")
        assertEquals(Membership.Member(home), on.households.join(code))
        ann = on.signIn("Ann")
        val id = newList()
        assertEquals(ListSharing.Done, lists.share(id))
        bob = on.signIn("Bob")
        on.read("lists/$id") // into the copy, as an open list holds it
        assertTrue(FirestoreItems(on.session, on.auth).add(id, ItemFields("Milk")) is ItemAdd.Added)
        assertTrue(on.session.awaitPendingWrites())
        // One of Bob's is from before the share, as on a list that was shared before; the others are from then on.
        val shared = checkNotNull(on.read("lists/$id").getTimestamp("historyFrom")).toDate()
        val before = checkNotNull(on.read("lists/$id").getTimestamp("createdAt")).toDate()
        seedLog(id, OLD, bob, before)
        seedLog(id, NEW, bob, shared)
        seedLog(id, ANNS, ann, shared)
        seedLog(id, CLOSED, null, shared)
        return id
    }

    /** A new list with a history of who is signed in, on the server. */
    private suspend fun newList(): String {
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        assertTrue(on.session.awaitPendingWrites())
        val now = FieldValue.serverTimestamp()
        val list = on.session.firestore().document("lists/$id")
        list.update("historyFrom", now, "updatedAt", now).await()
        return id
    }

    private fun seedLog(
        listId: String,
        log: String,
        uid: String?,
        since: Date,
    ) {
        val closed = if (uid == null) mapOf("until" to since) else emptyMap()
        EmulatorRest.seedFields("lists/$listId/history/$log", mapOf("uid" to uid, "since" to since) + closed)
        repeat(ENTRIES) {
            val path = "lists/$listId/history/$log/changes/" + "$it".padStart(20, '0')
            EmulatorRest.seedFields(path, mapOf("item" to "milk", "at" to since))
        }
    }

    /** The logs of [listId] that are open, whose each is, and all its entries, however few a log has lost. */
    private fun open(listId: String): Map<String, String> {
        val documents = EmulatorAdminReads.documents("lists/$listId/history")
        val logs = documents.associateBy { it.getString("name").takeLast(20) }
        for (log in logs.keys) {
            assertEquals(log, ENTRIES, EmulatorAdminReads.ids("lists/$listId/history/$log/changes").size)
        }
        return logs
            .mapValues { (_, log) -> log.getJSONObject("fields") }
            .onEach { (log, fields) -> assertEquals(log, fields.has("until"), owner(fields) == null) }
            .mapNotNull { (log, fields) -> owner(fields)?.let { log to it } }
            .toMap()
    }

    private fun owner(log: JSONObject) = log.getJSONObject("uid").opt("stringValue") as String?

    private fun namesBob(listId: String) =
        EmulatorAdminReads.documents("lists/$listId/items").any { bob in it.getJSONObject("fields").toString() }

    private val anns get() = mapOf(ANNS to ann)

    @Test
    fun theOwnLogsAreClosedOnceNoItemHoldsTheUidAndEveryEntryStays() =
        on.emulatorTest {
            val id = sharedList()
            val own = newList()
            seedLog(own, NEW, bob, Date())
            atClose = { assertFalse(namesBob(id)) }

            assertTrue(account.anonymiseOwnItems(bob, home))

            assertEquals(anns, open(id))
            assertEquals(2, closes)
            assertEquals(mapOf(NEW to bob), open(own)) // it goes with his list
            assertTrue(account.anonymiseOwnItems(bob, home)) // a run again finds nothing
            assertEquals(2, closes)
        }

    @Test
    fun aRunThatEndedAfterTheItemsOrBetweenTwoLogsIsFinishedByTheNext() =
        on.emulatorTest {
            val id = sharedList()
            for (closed in 0..1) { // none, then one of the two
                closes = 0
                atClose = { if (it == closed) throw ProcessEnd() }
                val end = runCatching { account.anonymiseOwnItems(bob, home) }.exceptionOrNull()
                assertTrue("$end", end is ProcessEnd)
                assertFalse(namesBob(id))
                assertEquals(2 - closed, (open(id) - ANNS).size)
            }
            closes = 0
            atClose = {}

            assertTrue(account.anonymiseOwnItems(bob, home))

            assertEquals(1, closes)
            assertEquals(anns, open(id))
        }

    @Test
    fun aLogThatMyOtherPhoneClosesJustBeforeIsRefusedAndNoFailure() =
        on.emulatorTest {
            val id = sharedList()
            atClose = { if (it == 0) for (log in listOf(OLD, NEW)) seedLog(id, log, null, Date()) }

            assertTrue(account.anonymiseOwnItems(bob, home))

            assertEquals(1, closes) // refused, and then none was found
            assertEquals(anns, open(id))
        }

    /** The items keep the uid then, so the log does too: an open log is closed after them, by the list's creator. */
    @Test
    fun aListUnsharedDuringItsItemsKeepsTheLogOpen() =
        on.emulatorTest {
            val id = sharedList()
            atPage = {
                val private = JSONObject().put("sharedWith", JSONObject().put("nullValue", JSONObject.NULL))
                val list = JSONObject().put("name", EmulatorRest.document("lists/$id")).put("fields", private)
                val mask = JSONObject().put("fieldPaths", JSONArray(listOf("sharedWith")))
                EmulatorRest.commitAsAdmin(JSONObject().put("update", list).put("updateMask", mask))
            }

            assertTrue(account.anonymiseOwnItems(bob, home))

            assertEquals(0, closes)
            assertTrue(namesBob(id))
            assertEquals(anns + mapOf(OLD to bob, NEW to bob), open(id))
        }

    /**
     * What is older than the share is the creator's to delete (M3.md H11), and what is over the day's budget waits for
     * the next start of whoever sees the list: neither holds the account up, and no log left behind names Bob.
     */
    @Test
    fun onAListBeingDeletedTheOwnLogsThatStayAreClosedAndItsHistoryHoldsNothingUp() =
        on.emulatorTest {
            val id = sharedList()
            on.signIn("Ann")
            val now = FieldValue.serverTimestamp()
            val list = on.session.firestore().document("lists/$id")
            list.update("deleting", true, "updatedAt", now).await()
            on.signIn("Bob")
            val all = HistoryBudget.WITH_ACCOUNT
            assertEquals(all, on.session.historyBudget.take(all, all))

            assertTrue(account.anonymiseOwnItems(bob, home))

            assertEquals(2, closes)
            assertEquals(anns, open(id))
            assertEquals(emptyList<String>(), EmulatorAdminReads.ids("lists/$id/items"))
        }

    /** A process that ends before a page or a close. */
    private class ProcessEnd : RuntimeException("the process ends here")

    private companion object {
        const val OLD = "bobsOldLog0000000000"
        const val NEW = "bobsNewLog0000000000"
        const val ANNS = "annsLog0000000000000"
        const val CLOSED = "closedLog00000000000"
        const val ENTRIES = 3
    }
}
