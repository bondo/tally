package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import dk.bjarkebjarke.tally.testing.android.SlowLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-176.1 SYNC-02.1 SYNC-02.4

/**
 * M2-176.1 (#1264) against the Auth and Firestore emulators (`ui` job) with the project's rules: a server listen of the
 * open list that ends before the server's denial of it came, on a phone whose [SlowLink] makes that time long.
 */
@RunWith(AndroidJUnit4::class)
class ClosedBeforeAnswerEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val screen = OpenListAccessEmulatorTest()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's phone behind [link], its watch stream open as in the app (the membership listener). */
    private class Phone(
        val link: SlowLink,
        val uid: String,
        val auth: FirebaseAuth,
        val session: FirestoreSession,
    ) {
        val user = session.firestore().document("users/$uid")
        val lists = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth))
        val items = FirestoreItems(session, auth)

        /** A list whose create the server does not take until the document is closed. */
        suspend fun heldList(): Pair<String, HeldDocument> {
            session.firestore().disableNetwork().await() // the document is held before the create is sent
            val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            val document = HeldDocument("lists/$listId")
            session.firestore().enableNetwork().await()
            user.get(Source.SERVER).await() // online again
            return listId to document
        }
    }

    private fun onSlowPhone(
        delayMs: Long,
        block: suspend CoroutineScope.(Phone) -> Unit,
    ) = on.emulatorTest(TIMEOUT_MS) {
        val uid = on.signIn("Ann")
        SlowLink(FirebaseEmulator.HOST, FirebaseEmulator.FIRESTORE_PORT, delayMs).use { link ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val app = FirebaseEmulator.slowApp(context, link.localPort)
            val auth = FirebaseAuth.getInstance(app)
            auth.signInWithCredential(GoogleAuthProvider.getCredential(on.googleToken("Ann"), null)).await()
            val session = FirestoreSession { FirebaseFirestore.getInstance(app) }
            val phone = Phone(link, uid, auth, session)
            phone.user.addSnapshotListener { _, _ -> }
            try {
                phone.user.get(Source.SERVER).await()
                block(phone)
            } finally {
                session.clear()
                auth.signOut()
            }
        }
    }

    /** Someone else's list, which Ann cannot read until [access]. */
    private fun othersList(): String =
        UUID.randomUUID().toString().also { id ->
            val list = arrayOf("kind" to str("PLAIN"), "name" to str("Groceries"), "createdBy" to str("bob"))
            EmulatorRest.commitAsAdmin(update("lists/$id", *list, "itemCount" to int(0)), idempotent = true)
            item(id, "Milk")
        }

    private fun item(
        listId: String,
        name: String,
    ) = EmulatorRest.commitAsAdmin(update("lists/$listId/items/another", "name" to str(name)), idempotent = true)

    private fun access(
        listId: String,
        uid: String,
    ) = EmulatorRest.commitAsAdmin(update("lists/$listId", "createdBy" to str(uid)), idempotent = true)

    private suspend fun CoroutineScope.assertOpens(
        phone: Phone,
        listId: String,
    ) = with(screen) {
        opened(listId, phone.items) { shown ->
            shown.until("the list") { it != OpenList.Loading }
            shown.assertFollowsTheServer(listId)
        }
    }

    /** Someone creates a list, sees it load, goes back and opens it again. */
    @Test
    fun aListClosedBeforeTheServerDeniedItOpensOnceItsCreateLanded() =
        onSlowPhone(SLOW_MS) { phone ->
            val (listId, document) = phone.heldList()
            document.use { with(screen) { opened(listId, phone.items) { delay(BEFORE_ANSWER_MS) } } }
            phone.session.awaitPendingWrites()
            assertOpens(phone, listId)
        }

    /** One denial ends the list, close before the other. A race: a run can pass without the fix, so several lists. */
    @Test
    fun aListRefusedAndThenSharedOpens() =
        onSlowPhone(0) { phone ->
            repeat(LISTS) { _ ->
                val listId = othersList()
                with(screen) {
                    opened(listId, phone.items) { shown -> shown.until("access lost") { it == OpenList.AccessLost } }
                }
                access(listId, phone.uid)
                assertOpens(phone, listId)
            }
        }

    /** The server had answered both listeners; the denial of the items' is on its way when the list doc's ends it. */
    @Test
    fun aListOpenWhenItsAccessIsTakenAwayOpensOnceSharedAgain() =
        onSlowPhone(SLOW_MS) { phone ->
            val listId = othersList()
            access(listId, phone.uid)
            with(screen) {
                opened(listId, phone.items) { shown ->
                    shown.until("the server's answers") { (it as? OpenList.Open)?.items?.size == 1 }
                    access(listId, "bob")
                    delay(BEFORE_ANSWER_MS)
                    item(listId, "Bread") // makes the server check the listener on the items
                    shown.until("access lost") { it == OpenList.AccessLost }
                }
            }
            delay(SLOW_MS) // the other denial has come
            access(listId, phone.uid)
            assertOpens(phone, listId)
        }

    // trace: M2-225 SYNC-02.4

    /** Ann's removal from the household ends the list; the denials of its own listeners are on their way. */
    @Test
    fun aListLostWithItsHouseholdOpensOnceItsMemberIsBack() =
        onSlowPhone(SLOW_MS) { phone ->
            val listId = othersList()
            val home = "household-$listId"
            val member = update("households/$home/members/${phone.uid}", "displayName" to str("Ann"))
            val live = JSONObject().put("booleanValue", false)
            EmulatorRest.commitAsAdmin(
                update("households/$home", "deleted" to live, "name" to str("Home"), "ownerUid" to str("bob")),
                member,
                update("lists/$listId", "sharedWith" to str(home)),
                idempotent = true,
            )
            with(screen) {
                opened(listId, phone.items) { shown ->
                    shown.until("the server's answers") { (it as? OpenList.Open)?.items?.size == 1 }
                    delay(3 * SLOW_MS) // the listens on the household, which start now, are answered
                    val path = EmulatorRest.document("households/$home/members/${phone.uid}")
                    EmulatorRest.commitAsAdmin(JSONObject().put("delete", path), idempotent = true)
                    delay(BEFORE_ANSWER_MS)
                    access(listId, "cleo")
                    item(listId, "Bread") // the server checks both of the list's listeners
                    shown.until("access lost") { it == OpenList.AccessLost }
                }
            }
            delay(SLOW_MS)
            with(screen) { phone.session.untilDenied(listId) }
            EmulatorRest.commitAsAdmin(member, idempotent = true)
            assertOpens(phone, listId)
        }

    /** The denial of the listen before, still on its way, says nothing of the list opened again. */
    @Test
    fun aListOpenedAgainBeforeAnOldDenialArrivesStaysOpen() =
        onSlowPhone(SLOW_MS) { phone ->
            val listId = othersList()
            with(screen) { opened(listId, phone.items) { delay(BEFORE_ANSWER_MS) } }
            access(listId, phone.uid)
            assertOpens(phone, listId)
        }

    @Test
    fun aListStillRefusedWhenOpenedAgainIsAccessLostAndASignOutForgetsItsListens() =
        onSlowPhone(4 * SLOW_MS) { phone ->
            // a pause of the device must not outlast the wait for the denial
            val listId = othersList()
            with(screen) {
                opened(listId, phone.items) { delay(BEFORE_ANSWER_MS) }
                opened(listId, phone.items) { shown -> shown.until("access lost") { it == OpenList.AccessLost } }
                opened(listId, phone.items) { delay(BEFORE_ANSWER_MS) }
            }
            assertTrue(phone.session.unanswered.on(listKey(listId)))
            phone.session.clear()
            assertFalse(phone.session.unanswered.on(listKey(listId)))
        }

    /** While the connection returns, the client fails a server read at once, though its listen is sent (R2-02). */
    @Test
    fun aShareWhileTheConnectionReturnsLeavesTheListFollowingTheServer() =
        onSlowPhone(SLOW_MS) { phone ->
            val (listId, document) = phone.heldList()
            with(screen) {
                opened(listId, phone.items) { shown ->
                    document.use { _ ->
                        shown.until("the phone's own copy") { it is OpenList.Open }
                        delay(2 * SLOW_MS) // denied
                        phone.link.cut()
                        phone.shareUntil(online = false, listId)
                        phone.link.restore()
                        phone.shareUntil(online = true, listId)
                    }
                    phone.session.awaitPendingWrites()
                    shown.assertFollowsTheServer(listId)
                    assertEquals(ListSharing.NoHousehold, withTimeoutOrNull(WAIT_MS) { phone.lists.share(listId) })
                }
            }
        }

    // trace: M2-270.6.1

    /** As a Share: the first choice of My order reads the items, which Ann may not read as the connection returns. */
    @Test
    fun aChoiceOfMyOrderWhileTheConnectionReturnsLeavesTheListToBeOpened() =
        onSlowPhone(SLOW_MS) { phone ->
            val listId = othersList()
            EmulatorRest.commitAsAdmin(update("lists/$listId", "itemCount" to int(1)), idempotent = true)
            access(listId, phone.uid)
            phone.lists.overview().first { it?.lists?.size == 1 } // the list, without its item
            val orders = FirestoreItemOrders(phone.session, phone.auth)
            val choose: suspend () -> Unit = { orders.choose(listId, ItemOrder.HAND) }
            phone.link.cut()
            phone.shareUntil(online = false, listId, choose)
            access(listId, "bob")
            phone.link.restore()
            phone.shareUntil(online = true, listId, choose)
            delay(2 * SLOW_MS) // the last denial has come
            access(listId, phone.uid)
            assertOpens(phone, listId)
        }

    /** Does [tap], a Share of [listId], every [POLL_MS] till the phone is [online]: it answers a server read. */
    private suspend fun Phone.shareUntil(
        online: Boolean,
        listId: String,
        tap: suspend () -> Unit = { lists.share(listId) },
    ) = withTimeout(WAIT_MS) {
        while (runCatching { user.get(Source.SERVER).await() }.isSuccess != online) {
            withTimeoutOrNull(2 * SLOW_MS) { tap() }
            delay(POLL_MS)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 120_000L
        const val WAIT_MS = 10_000L
        const val SLOW_MS = 500L

        /** The listens are sent, and [SLOW_MS] still holds their denials. */
        const val BEFORE_ANSWER_MS = 200L
        const val LISTS = 25
        const val POLL_MS = 20L
    }
}
