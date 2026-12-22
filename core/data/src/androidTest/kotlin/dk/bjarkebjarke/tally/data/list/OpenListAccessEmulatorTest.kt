package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-176 SYNC-01.2 SYNC-02.1 SYNC-02.4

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

    /** Opens [listId] as the screen does, for [block], which reads what it shows. */
    private suspend fun CoroutineScope.opened(
        listId: String,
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
    private suspend fun MutableStateFlow<OpenList>.until(
        what: String,
        test: (OpenList) -> Boolean,
    ) {
        try {
            withTimeout(WAIT_MS) { first(test) }
        } catch (expected: TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for $what; the list showed $value", expected)
        }
    }

    private suspend fun MutableStateFlow<OpenList>.untilItems(vararg names: String) =
        until("the items ${names.toList()}") { state ->
            (state as? OpenList.Open)?.items?.map { it.name }?.toSet() == names.toSet()
        }

    /** Another phone renames [listId] and adds an item: only two listeners the server answers show both. */
    private suspend fun MutableStateFlow<OpenList>.assertFollowsTheServer(listId: String) {
        EmulatorRest.commitAsAdmin(
            update("lists/$listId", "name" to str("Renamed")),
            update("lists/$listId/items/another", "name" to str("Another")),
            idempotent = true,
        )
        until("another phone's rename and item") { state ->
            (state as? OpenList.Open)?.let { it.list.name == "Renamed" && it.items.any { i -> i.id == "another" } } ==
                true
        }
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
                delay(DENIED_MS)
                held(listId, shown)
                document.close()
                db.waitForPendingWrites().await()
                released(listId, shown)
            }
        } finally {
            runCatching { document.close() } // a second release fails, and changes nothing
        }
    }

    /** [block] as Ann, with the watch stream open before a list is. */
    private fun asAnn(block: suspend CoroutineScope.() -> Unit) =
        on.emulatorTest {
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
                },
                released = { listId, shown ->
                    shown.assertFollowsTheServer(listId)
                    shown.untilItems("Dune", "Alien", "Another")
                },
            )
        }

    /** A list of Ann's on her phone, shared with Bob, who is signed in on [on]'s phone; [block] as Bob. */
    private fun withAnnsSharedList(block: suspend CoroutineScope.(listId: String, anns: FirestoreLists) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
            on.signIn("Bob")
            on.households.join(code)
            val phone2 = SecondPhone(on)
            try {
                phone2.signIn("Ann")
                val anns =
                    FirestoreLists(phone2.session, phone2.auth, FirestoreCurrentMembership(phone2.session, phone2.auth))
                val listId = (anns.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
                phone2.session
                    .firestore()
                    .waitForPendingWrites()
                    .await()
                assertEquals(ListSharing.Done, anns.share(listId))
                block(listId, anns)
            } finally {
                phone2.session.clear()
                phone2.auth.signOut()
            }
        }

    @Test
    fun aListItsOwnerStopsSharingWhileItIsOpenIsAccessLost() =
        withAnnsSharedList { listId, anns ->
            opened(listId) { shown ->
                shown.until("the shared list") { it is OpenList.Open }
                assertEquals(ListSharing.Done, anns.stopSharing(listId))
                shown.until("access lost") { it == OpenList.AccessLost }
            }
        }

    @Test
    fun aListSharedAgainAfterItWasLostWhileOpenOpensAndFollowsTheServer() =
        withAnnsSharedList { listId, anns ->
            opened(listId) { shown ->
                shown.until("the shared list") { it is OpenList.Open }
                assertEquals(ListSharing.Done, anns.stopSharing(listId))
                shown.until("access lost") { it == OpenList.AccessLost }
            }
            assertEquals(ListSharing.Done, anns.share(listId))
            opened(listId) { shown -> shown.assertFollowsTheServer(listId) }
        }

    private companion object {
        const val WAIT_MS = 10_000L
        const val LISTS = 5

        /** For both listens to be denied while the create is held; too short, and a list opens without a denial. */
        const val DENIED_MS = 300L
    }
}
