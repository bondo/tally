package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-176 SYNC-02.1 SYNC-02.4

/**
 * M2-176 (#1264, #790) against the Auth and Firestore emulators (`ui` job) with the project's rules: the listeners of
 * [FirestoreItems.open] while the server denies them. A list opened before its create reached the server, held back by
 * [HeldDocument] with the phone online, and one whose owner stops sharing it while it is open.
 */
@RunWith(AndroidJUnit4::class)
class OpenListAccessEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Opens [listId] of [items] as the screen does, for [block], which reads what it shows. */
    internal suspend fun CoroutineScope.opened(
        listId: String,
        items: FirestoreItems = this@OpenListAccessEmulatorTest.items,
        block: suspend (MutableStateFlow<OpenList>) -> Unit,
    ) {
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        val screen = launch { items.open(listId).collect { shown.value = it } }
        try {
            block(shown)
        } finally {
            screen.cancelAndJoin()
        }
    }

    /** Waits till this list passes [test]; a timeout fails naming [what] and the state it stuck in. */
    internal suspend fun MutableStateFlow<OpenList>.until(
        what: String,
        test: (OpenList) -> Boolean,
    ) {
        try {
            withTimeout(WAIT_MS) { first(test) }
        } catch (expected: TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for $what; the list showed $value", expected)
        }
    }

    internal suspend fun MutableStateFlow<OpenList>.untilItems(vararg names: String) =
        until("the items ${names.toList()}") { state ->
            (state as? OpenList.Open)?.items?.map { it.name }?.toSet() == names.toSet()
        }

    /** Another phone renames [listId] and adds an item: only two listeners the server answers show both. */
    internal suspend fun MutableStateFlow<OpenList>.assertFollowsTheServer(listId: String) {
        EmulatorRest.commitAsAdmin(
            update("lists/$listId", "name" to str("Renamed")),
            update("lists/$listId/items/another", "name" to str("Another")),
            idempotent = true,
        )
        until("another phone's rename and item") { state ->
            (state as? OpenList.Open)?.let { it.list.name == "Renamed" && it.items.any { i -> i.name == "Another" } } ==
                true
        }
    }

    /** Till the denials of the open list's listeners on [listId] came, those it waits for. */
    internal suspend fun FirestoreSession.untilDenied(listId: String) =
        withTimeout(WAIT_MS) {
            while (unanswered.on(listKey(listId)) || unanswered.on(itemsKey(listId))) delay(POLL_MS)
        }

    /** Till the phone's unsent changes are, or are no longer, seen (SYNC-01's banner, M2.md L19). */
    private suspend fun untilUnsent(seen: Boolean) =
        withTimeout(WAIT_MS) { while (on.session.unsentChangesSeen() != seen) delay(POLL_MS) }

    /**
     * Till the server has denied the open list's listens on [listId]: it denies a later one, on a query of its own, as
     * a second listener on the open list's own query would keep the client's listen and hide #1264.
     */
    private suspend fun denied(listId: String) {
        untilUnsent(true) // the open list's listeners are registered
        val denial = CompletableDeferred<Unit>()
        val items = on.session.firestore().collection("lists/$listId/items")
        val probe = items.limit(1).addSnapshotListener { _, error -> if (error != null) denial.complete(Unit) }
        try {
            withTimeout(WAIT_MS) { denial.await() }
        } finally {
            probe.remove()
        }
        delay(DENIED_MS)
    }

    /**
     * Opens a list whose create the server does not take until [held], given the open list, has ended; then [released]
     * once it has. The watch stream runs already, as in the app (the membership listener).
     */
    private suspend fun CoroutineScope.openedBeforeItsCreate(
        held: suspend (listId: String, shown: MutableStateFlow<OpenList>) -> Unit,
        released: suspend (listId: String, shown: MutableStateFlow<OpenList>) -> Unit,
    ) {
        val db = on.session.firestore()
        db.disableNetwork().await() // create() picks the id, and the document is held before the create is sent
        val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
        val document = HeldDocument("lists/$listId")
        try {
            db.enableNetwork().await()
            opened(listId) { shown ->
                denied(listId)
                held(listId, shown)
                document.close()
                db.waitForPendingWrites().await()
                released(listId, shown)
            }
        } finally {
            runCatching { document.close() }.let {} // a second release fails, and changes nothing
        }
    }

    /** [block] as Ann, with the watch stream open before a list is. */
    private fun asAnn(block: suspend CoroutineScope.() -> Unit) =
        on.emulatorTest(TIMEOUT_MS) {
            val ann = on.signIn("Ann")
            val membership = on.session.firestore().document("users/$ann")
            val stream = membership.addSnapshotListener { _, _ -> }
            try {
                block()
            } finally {
                stream.remove()
            }
        }

    /** Which of the two denials comes first, and how close the other is, differs per run (#1264): so several lists. */
    @Test
    fun aListOpenedBeforeItsCreateReachesTheServerOpensAndFollowsTheServer() =
        asAnn {
            repeat(LISTS) {
                openedBeforeItsCreate(
                    held = { _, _ -> },
                    released = { listId, shown ->
                        shown.until("the new list") { it is OpenList.Open }
                        shown.assertFollowsTheServer(listId)
                    },
                )
            }
        }

    /** Not with the network off as well (#790): that hung a later test in some runs; the R2-01 test has not so far. */
    @Test
    fun aListDeniedWhileItsCreateIsQueuedShowsTheChangesMadeMeanwhile() =
        asAnn {
            openedBeforeItsCreate(
                held = { listId, shown ->
                    shown.until("the phone's own copy") { it is OpenList.Open }
                    assertTrue(items.add(listId, ItemFields("Dune")) is ItemAdd.Added)
                    shown.untilItems("Dune")
                    assertTrue(items.add(listId, ItemFields("Alien")) is ItemAdd.Added)
                    shown.untilItems("Dune", "Alien")
                    untilUnsent(true)
                },
                released = { listId, shown ->
                    shown.assertFollowsTheServer(listId)
                    shown.untilItems("Dune", "Alien", "Another")
                    untilUnsent(false)
                },
            )
        }

    /** The client passes the denial of the share's server read to every listener of its query (R1-01). */
    @Test
    fun aShareRefusedWhileTheCreateIsQueuedLeavesTheListOpen() =
        asAnn {
            openedBeforeItsCreate(
                held = { listId, shown ->
                    shown.until("the phone's own copy") { it is OpenList.Open }
                    assertEquals(ListSharing.Failed, lists.share(listId))
                    assertTrue(items.add(listId, ItemFields("Dune")) is ItemAdd.Added)
                    shown.untilItems("Dune")
                },
                released = { listId, shown -> shown.assertFollowsTheServer(listId) },
            )
        }

    /**
     * A server read that ends for lack of a connection makes the client lose a query with a cache-only listener: the
     * next read's denial reaches nobody (R2-01). A Share reads the list doc, an export the items.
     */
    @Test
    fun aShareRetriedAfterALostConnectionLeavesTheListOpen() =
        asAnn {
            openedBeforeItsCreate(
                held = { listId, shown ->
                    shown.until("the phone's own copy") { it is OpenList.Open }
                    val db = on.session.firestore()
                    db.disableNetwork().await()
                    assertServerReadsFail(listId)
                    db.enableNetwork().await()
                    assertServerReadsFail(listId)
                },
                released = { listId, shown -> shown.assertFollowsTheServer(listId) },
            )
        }

    private suspend fun assertServerReadsFail(listId: String) {
        assertEquals(ListSharing.Failed, withTimeoutOrNull(WAIT_MS) { lists.share(listId) })
        val read = on.session.items(listId).get(Source.SERVER)
        val failed = withTimeoutOrNull(WAIT_MS) { runCatching { read.await() }.exceptionOrNull() }
        assertTrue("the read of the items answered $failed", failed is FirebaseFirestoreException)
    }

    /** Ann, on a second phone, stops sharing the list Bob has open on [on]'s (#790). */
    @Test
    fun aListItsOwnerStopsSharingWhileItIsOpenIsAccessLost() =
        on.emulatorTest {
            on.signIn("Ann")
            val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
            on.signIn("Bob")
            on.households.join(code)
            val phone2 = SecondPhone(on)
            try {
                phone2.signIn("Ann")
                val member = FirestoreCurrentMembership(phone2.session, phone2.auth)
                val anns = FirestoreLists(phone2.session, phone2.auth, member)
                val listId = (anns.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
                assertTrue(phone2.session.awaitPendingWrites())
                assertEquals(ListSharing.Done, anns.share(listId))
                opened(listId) { shown ->
                    shown.assertFollowsTheServer(listId)
                    assertEquals(ListSharing.Done, anns.stopSharing(listId))
                    shown.until("access lost") { it == OpenList.AccessLost }
                }
            } finally {
                phone2.session.clear()
                phone2.auth.signOut()
            }
        }

    private companion object {
        const val WAIT_MS = 10_000L

        /** With 5, the test passed on the code before the fix in about half of its runs (S1-01 of #1324). */
        const val LISTS = 25
        const val TIMEOUT_MS = 120_000L

        /** A margin for the open list's two denials: the server may answer the later listen first. */
        const val DENIED_MS = 100L
        const val POLL_MS = 20L
    }
}
