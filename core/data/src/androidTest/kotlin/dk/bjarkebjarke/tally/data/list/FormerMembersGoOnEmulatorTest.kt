package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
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
import java.util.concurrent.CopyOnWriteArrayList

// trace: M2-385 HH-05.3 HH-05.4

/**
 * M2-385 against the Auth and Firestore emulators (`ui` job) with the project's rules: what an open list started to
 * take off its items goes on after the list is left, till it is done, the list is opened again or the user signs out.
 * Ann owns the household Home, Dan is in it, and Bob, whose items her shared list holds, no longer is.
 */
@RunWith(AndroidJUnit4::class)
class FormerMembersGoOnEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private lateinit var dan: String
    private lateinit var listId: String

    /** The pages and the server reads of the passes, as they come; [atPage] runs before each page is sent. */
    private val pages = CopyOnWriteArrayList<List<String>>()
    private val reads = CopyOnWriteArrayList<String>()

    @Volatile private var atPage: suspend (page: Int) -> Unit = {}

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's list, shared with Home, with [items] of Bob's; Ann is signed in at the end. */
    private suspend fun bobsItems(items: Int) {
        val ann = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        dan = on.signIn("Dan")
        assertEquals(Membership.Member(home), on.households.join(code))
        val lists = on.session.firestore().collection("lists")
        listId = lists.document().id
        val time = JSONObject().put("timestampValue", "2026-01-01T00:00:00Z")
        val made = arrayOf("createdAt" to time, "updatedAt" to time)
        val shared = arrayOf("kind" to str("PLAIN"), "name" to str("Films"), "sharedWith" to str(home))
        val counts = arrayOf("schemaVersion" to int(1), "itemCount" to int(items), "haveCount" to int(0))
        val bobs =
            arrayOf(
                "createdBy" to str(BOB),
                "updatedBy" to str(BOB),
                "have" to JSONObject().put("booleanValue", false),
            )
        val writes =
            List(items) {
                update("lists/$listId/items/${lists.document().id}", "name" to str("Bob's $it"), *bobs, *made)
            } + update("lists/$listId", "createdBy" to str(ann), *shared, *counts, *made)
        EmulatorRest.commitAsAdmin(*writes.toTypedArray(), idempotent = true)
        on.signIn("Ann")
    }

    private fun former(
        session: FirestoreSession,
        auth: FirebaseAuth,
    ) = FirestoreFormerMembers(session, auth, { reads += it }) { page ->
        pages += page
        atPage(pages.size)
    }

    /** Opens the list, till the pass it started is at page [till], and leaves it. */
    private suspend fun openAndLeave(
        till: Int,
        session: FirestoreSession = on.session,
        auth: FirebaseAuth = on.auth,
    ) = coroutineScope {
        val items = FirestoreItems(session, auth, { 2026 }, former(session, auth))
        val screen = launch { items.open(listId).collect {} }
        until { pages.size >= till }
        screen.cancelAndJoin()
    }

    /** How many items still name Bob on the server. */
    private fun bobs(): Int =
        EmulatorAdminReads.documents("lists/$listId/items").count { item ->
            val fields = item.getJSONObject("fields")
            listOf("createdBy", "updatedBy").any { fields.getJSONObject(it).optString("stringValue") == BOB }
        }

    private suspend fun until(done: () -> Boolean) = withTimeout(WAIT_MS) { while (!done()) delay(POLL_MS) }

    /** The pass stops before it sends its second page, till [go]; [ended] once it was cancelled there. */
    private inner class Held {
        val go = CompletableDeferred<Unit>()

        @Volatile var ended = false

        init {
            atPage = { page -> if (page == 2) go.runCatching { await() }.onFailure { ended = true }.getOrThrow() }
        }
    }

    private fun test(block: suspend CoroutineScope.() -> Unit) = on.emulatorTest(TEST_MS, block)

    @Test
    fun aLongListLeftAtOnceLosesEveryIdOfAFormerMember() =
        test {
            bobsItems(LONG)
            val pass = Held()
            openAndLeave(till = 2)
            assertEquals(LONG - 3, bobs())
            pass.go.complete(Unit)
            until { pages.size == LONG / 3 && bobs() == 0 }
            assertEquals(LONG / 3, pages.size) // one pass, each page once
        }

    @Test
    fun aSecondOpenEndsThePassOfTheFirstAndDoesTheRest() =
        test {
            bobsItems(SHORT)
            val first = Held()
            openAndLeave(till = 2)
            assertEquals(false, first.ended) // it goes on without the screen
            openAndLeave(till = 3)
            until { bobs() == 0 }
            assertTrue(first.ended)
            assertEquals(SHORT / 3 + 1, pages.size) // the page held was never sent by the first
        }

    @Test
    fun aSignOutWaitsForNoPassAndThePassDoesNotGoOnAsTheNextUser() =
        test {
            bobsItems(SHORT)
            val pass = Held()
            openAndLeave(till = 2)
            assertTrue(on.session.awaitPendingWrites())
            on.session.awaitRefusedChanges()
            on.signIn("Dan") // who may take Bob's id off too
            until { pass.ended }
            delay(QUIET_MS)
            assertTrue(on.session.awaitPendingWrites())
            assertEquals(SHORT - 3, bobs())
            openAndLeave(till = 3) // Dan's own open does the rest
            until { bobs() == 0 }
        }

    /** Firebase can change the user by itself, before anything clears the instance or ends the pass. */
    @Test
    fun aPassSendsNothingOnceAnotherUserIsSignedIn() =
        test {
            bobsItems(SHORT)
            val list = checkNotNull(ListDocs.toList(on.read("lists/$listId")))
            val all = on.session.items(listId).get(Source.SERVER)
            val pass = Held()
            val running = launch { former(on.session, on.auth).anonymise(list, serverItems(all.await())) }
            until { pages.size == 2 }
            on.auth.signInWithCredential(GoogleAuthProvider.getCredential(on.googleToken("Dan"), null)).await()
            pass.go.complete(Unit)
            withTimeout(WAIT_MS) { running.join() }
            assertTrue(on.session.awaitPendingWrites())
            assertEquals(SHORT - 3, bobs())
        }

    /** Dan edits an item of every second page just before it is sent: four are denied, never two in a row. */
    @Test
    fun editsByOthersBetweenPagesThatLandDoNotEndThePass() =
        test {
            bobsItems(SHORT)
            atPage = { page ->
                val item = "lists/$listId/items/${pages.last().last()}"
                if (page % 2 == 1) EmulatorRest.commitAsAdmin(update(item, "updatedBy" to str(dan)))
            }
            openAndLeave(till = 2)
            until { bobs() == 0 }
            assertTrue("${pages.size} pages", pages.size >= 8) // four denied, and those that landed
        }

    @Test
    fun aDeleteOfTheListWaitsForNoPassAndEndsIt() =
        test {
            bobsItems(SHORT)
            val pass = Held()
            openAndLeave(till = 2)
            assertEquals(ListDeletion.Deleted, withTimeout(WAIT_MS) { lists().delete(listId) })
            pass.go.complete(Unit)
            until { "lists/$listId" in reads } // the page failed, and the list is looked for once
            delay(QUIET_MS)
            assertEquals(2, pages.size)
            assertEquals(emptyList<String>(), EmulatorAdminReads.ids("lists/$listId/items"))
        }

    @Test
    fun aListThatStopsBeingSharedStillLosesTheIds() =
        test {
            bobsItems(SHORT)
            val pass = Held()
            openAndLeave(till = 2)
            assertEquals(ListSharing.Done, withTimeout(WAIT_MS) { lists().stopSharing(listId) })
            pass.go.complete(Unit)
            until { bobs() == 0 }
        }

    @Test
    fun aLostConnectionStopsThePassUntilItIsBack() =
        test {
            bobsItems(SHORT)
            on.withLinkedPhone("Ann") { phone ->
                atPage = { page -> if (page == 2) phone.link.cut() }
                openAndLeave(till = 2, phone.session, phone.auth)
                delay(QUIET_MS)
                assertEquals(SHORT - 3, bobs())
                assertEquals(2, pages.size) // the page waits for its answer
                phone.link.restore()
                until { bobs() == 0 }
            }
        }

    private fun lists() = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))

    private companion object {
        const val BOB = "bob"
        const val LONG = 300
        const val SHORT = 12
        const val TEST_MS = 150_000L
        const val WAIT_MS = 100_000L
        const val POLL_MS = 100L
        const val QUIET_MS = 1_000L // time for a page to be sent, had the pass gone on
    }
}
