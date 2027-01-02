package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.LinkedPhone
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList

// trace: M3-13.1 ITEM-06.12 LIST-08.8

/**
 * The open list takes who is gone out of their changes (M3.md H9) on the emulators (`ui` job) with the project's rules:
 * Ann's list, shared with Bob, Cat and Dan, with an item of each. No app writes a history yet (M3-15.1), so the logs,
 * with two entries each, are seeded past the rules, as are Bob's and Cat's member docs, and what is left is read past
 * them. Before each close no item may name the log's writer; then [atClose] runs.
 */
@RunWith(AndroidJUnit4::class)
class FormerLogsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val id = List(20) { ('a'..'z').random() }.joinToString("")
    private val list = "lists/$id"
    private val uid = mutableMapOf("Bob" to "bob", "Cat" to "cat")
    private val reads = CopyOnWriteArrayList<String>()
    private val closes = CopyOnWriteArrayList<String>()
    private val tooEarly = CopyOnWriteArrayList<String>()
    private lateinit var home: String

    @Volatile private var atClose: suspend (close: Int) -> Unit = {}

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** [block] with the list and its logs there and Ann signed in; every entry is there after it. */
    private fun test(block: suspend CoroutineScope.() -> Unit) =
        on.emulatorTest {
            uid["Ann"] = on.signIn("Ann")
            home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            uid["Dan"] = on.signIn("Dan")
            assertEquals(Membership.Member(home), on.households.join(code))
            listOf("Bob", "Cat").forEach(::joins)
            val fields = mapOf("kind" to "PLAIN", "name" to "Films", "createdBy" to uid["Ann"], "sharedWith" to home)
            val counts = mapOf("schemaVersion" to 1, "itemCount" to uid.size, "haveCount" to 0, "historyFrom" to SHARED)
            EmulatorRest.seedFields(list, fields + counts + TIMES)
            for (name in uid.keys) EmulatorRest.seedFields("$list/items/$name", item(name))
            for ((log, who) in LOGS) {
                val start = mapOf("since" to (if ("Old" in log) MADE else SHARED))
                EmulatorRest.seedFields("$list/history/$log", log(who) + start)
                for (entry in entries(log)) EmulatorRest.seedFields(entry, mapOf("item" to "Bob", "at" to SHARED))
            }
            on.signIn("Ann")
            block()
            assertEquals(emptyList<String>(), tooEarly)
            assertTrue(LOGS.keys.flatMap(::entries).all { EmulatorAdminReads.exists(it) })
        }

    private fun entries(log: String) = List(2) { "$list/history/$log/changes/0000000000000000000$it" }

    private fun joins(name: String) =
        EmulatorRest.seedFields("households/$home/members/${uid[name]}", mapOf("role" to "member", "joinedAt" to MADE))

    private fun leave(vararg names: String) {
        val members = names.map { EmulatorRest.document("households/$home/members/${uid[it]}") }
        members.forEach { EmulatorRest.commitAsAdmin(JSONObject().put("delete", it), idempotent = true) }
    }

    private fun item(name: String) =
        mapOf("name" to name, "have" to false, "createdBy" to uid[name], "updatedBy" to uid[name]) + TIMES

    private fun log(who: String?) =
        mapOf("uid" to uid[who], "since" to SHARED) + if (who == null) mapOf("until" to SHARED) else emptyMap()

    private fun names(collection: String) =
        EmulatorAdminReads.documents("$list/$collection").associate { doc ->
            doc.getString("name").substringAfterLast('/') to uid.filterValues { "\"$it\"" in "$doc" }.keys
        }

    private fun open() = names("history").filterValues { it.isNotEmpty() }.mapValues { it.value.single() }

    private fun named() = names("items").values.flatten().toSet()

    private fun logsOf(vararg names: String) = LOGS.filterValues { it in names }

    private fun former(phone: LinkedPhone?) =
        FirestoreFormerMembers(phone?.session ?: on.session, phone?.auth ?: on.auth, { path ->
            val log = path.substringAfter("/history/", "")
            if (log.isEmpty()) {
                reads += path
            } else {
                closes += log
                if (LOGS[log] in named()) tooEarly += log
                atClose(closes.size)
            }
        })

    private fun items(phone: LinkedPhone? = null) =
        FirestoreItems(phone?.session ?: on.session, phone?.auth ?: on.auth, { 2026 }, former(phone))

    /** A pass over the list as who is signed in reads it, made [early] seconds before; [late] runs after the read. */
    private suspend fun pass(
        early: Long = 0,
        late: () -> Unit = {},
    ) {
        val read = checkNotNull(ListDocs.toList(on.read(list))).run { copy(createdAt = createdAt.minusSeconds(early)) }
        val items = on.session.items(id).get(Source.SERVER)
        former(null).anonymise(read, serverItems(items.await()).also { late() })
    }

    private suspend fun until(done: () -> Boolean) = withTimeout(WAIT_MS) { while (!done()) delay(POLL_MS) }

    private fun whoIsGoneIsTakenOutBy(opener: String) =
        test {
            leave("Bob", "Cat")
            on.signIn(opener)
            val screen = launch { items().open(id).collect {} }
            until { open() == logsOf("Ann", "Dan") }
            assertEquals(setOf("Ann", "Dan"), named())
            assertEquals(3, closes.size)
            assertEquals(listOf("$list/history", "households/$home/members") + List(4) { "$list/items" }, reads)
            screen.cancelAndJoin()
        }

    @Test
    fun theCreatorClosesTheLogsOfWhoLeftOrWasRemovedOnceNoItemNamesThem() = whoIsGoneIsTakenOutBy("Ann")

    @Test
    fun aMemberClosesThemToo() = whoIsGoneIsTakenOutBy("Dan")

    private fun onlyTheCreatorsLogsStayOpenAfter(end: suspend () -> Unit) =
        test {
            end()
            pass()
            assertEquals(logsOf("Ann"), open())
            assertEquals(setOf("Ann"), named())
            assertEquals(listOf("$list/history") + List(6) { "$list/items" }, reads) // no members
        }

    @Test
    fun onAListNoLongerSharedOnlyTheCreatorsLogsStayOpen() =
        onlyTheCreatorsLogsStayOpenAfter { assertEquals(ListSharing.Done, lists.stopSharing(id)) }

    @Test
    fun onceTheHouseholdIsDeletedOnlyTheCreatorsLogsStayOpen() =
        onlyTheCreatorsLogsStayOpenAfter { assertEquals(Deletion.Deleted, on.households.deleteHousehold(home)) }

    @Test
    fun aRunThatEndedAnywhereIsFinishedByTheNext() =
        test {
            leave("Bob", "Cat")
            for (closed in 0..2) { // it ends before the first, between two of Bob's, and between his and Cat's
                closes.clear()
                atClose = { if (it == 2 || closed == 0) error("end") }
                assertEquals("end", runCatching { pass() }.exceptionOrNull()?.message)
                assertEquals(setOf("Ann", "Dan"), named())
                assertEquals(3 - closed, (open() - logsOf("Ann", "Dan").keys).size)
            }
            closes.clear()
            atClose = {}
            pass()
            EmulatorRest.seedFields("$list/items/Dan", item("Ann")) // Dan, a member, has a log and no item
            pass() // finds nothing
            assertEquals("households/$home/members", reads.last())
            assertEquals(1, closes.size)
            assertEquals(logsOf("Ann", "Dan"), open())
        }

    @Test
    fun aLogThatAnotherPhoneClosesJustBeforeIsRefusedAndTheRestIsClosed() =
        test {
            leave("Bob", "Cat")
            atClose = { if (it == 1) EmulatorRest.seedFields("$list/history/${closes.single()}", log(null)) }
            pass()
            assertEquals(3, closes.size)
            assertEquals(logsOf("Ann", "Dan"), open())
        }

    @Test
    fun aCloseSentOnceThePersonIsBackIsRefusedAndNobodyIsTold() =
        test {
            leave("Bob")
            on.withLinkedPhone("Ann") { phone ->
                atClose = { if (it == 1) phone.link.cut() }
                val items = items(phone)
                val told = CopyOnWriteArrayList<ItemDenial>()
                val telling = launch(start = CoroutineStart.UNDISPATCHED) { items.denials.collect { told += it } }
                val screen = launch { items.open(id).collect {} }
                until { closes.size == 1 }
                delay(QUIET_MS)
                screen.cancelAndJoin()
                joins("Bob")
                phone.link.restore()
                until { closes.size == 2 }
                assertTrue(phone.session.awaitPendingWrites())
                assertEquals(logsOf("Ann", "Bob", "Cat", "Dan"), open())
                assertEquals(emptyList<ItemDenial>(), told)
                telling.cancelAndJoin()
            }
        }

    /** Bob added or changed an item just after the list was read: his logs wait for the next open, Cat's do not. */
    @Test
    fun aLogStaysOpenWhileAnItemNamesItsWriter() =
        test {
            leave("Bob", "Cat")
            val db = on.session.firestore()
            on.sessions.freeSpace = { FreeSpace.LEAST.also { if ("$list/items" in reads) db.disableNetwork() } }
            pass { EmulatorRest.seedFields("$list/items/Late", item("Late") + ("createdBy" to uid["Bob"])) }
            on.sessions.freeSpace = { FreeSpace.LEAST }.also { db.enableNetwork().await() }
            assertEquals(LOGS.filterValues { it != null }, open()) // the copy, without Late, was not asked
            pass { EmulatorRest.seedFields("$list/items/Late", item("Late") + ("updatedBy" to uid["Bob"])) }
            assertEquals(logsOf("Ann", "Bob", "Dan"), open())
            pass()
            assertEquals(logsOf("Ann", "Dan"), open())
        }

    /** The copy shows Bob's item without his id from the moment its page is queued. */
    @Test
    fun aLogWaitsForThePageOnItsWayOfAPassThatTheNextOpenEnded() =
        test {
            leave("Bob")
            HeldDocument("$list/items/Bob").use {
                for (open in 1..2) {
                    val screen = launch { items().open(id).collect {} }
                    until { reads.count { it == "$list/history" } == open }
                    delay(QUIET_MS)
                    screen.cancelAndJoin()
                }
                assertEquals(emptyList<String>(), closes)
            }
            until { open() == logsOf("Ann", "Cat", "Dan") }
        }

    @Test
    fun aRefusedQueryAFullPhoneAndAnotherUserCloseNothingAndTheNextOpenGoesOn() =
        test {
            leave("Bob")
            pass(early = 1) // the rules refuse to list logs from before the list
            assertEquals(setOf("Ann", "Cat", "Dan"), named())
            atClose = { on.sessions.freeSpace = { FreeSpace.LEAST - 1 } }
            pass()
            on.sessions.freeSpace = { FreeSpace.LEAST }
            val dan = GoogleAuthProvider.getCredential(on.googleToken("Dan"), null)
            atClose = { on.auth.signInWithCredential(dan).await() } // by Firebase itself: nothing ended the pass
            pass()
            assertEquals(2, closes.size)
            assertEquals(logsOf("Ann", "Bob", "Cat", "Dan"), open())
            atClose = {}
            on.signIn("Ann")
            pass()
            assertEquals(logsOf("Ann", "Cat", "Dan"), open())
        }

    private companion object {
        const val WAIT_MS = 30_000L
        const val POLL_MS = 100L
        const val QUIET_MS = 1_000L // time for a close, had the pass gone on

        /** Each log and its writer; the old ones are from before the share, and one is closed. */
        val LOGS =
            listOf("AnnOld", "Ann", "BobOld", "Bob", "Cat", "Dan").associateWith { it.removeSuffix("Old") } +
                ("Closed" to null)
        val MADE: Date = Date.from(Instant.parse("2026-01-01T00:00:00.123Z"))
        val SHARED: Date = Date.from(Instant.parse("2026-02-01T00:00:00Z"))
        val TIMES = mapOf("createdAt" to MADE, "updatedAt" to MADE)
    }
}
