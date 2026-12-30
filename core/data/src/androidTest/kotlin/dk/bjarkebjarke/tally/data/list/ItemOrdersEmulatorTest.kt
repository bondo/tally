package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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

// trace: M2-270.5.1 ITEM-08.2 ITEM-08.11

/**
 * My order as it is followed (M2-270.5.1), on the Auth and Firestore emulators (`ui` job) with the project's rules:
 * Ann's list open on the test's app, her [SecondPhone] writing the order as raw documents, as no screen writes it yet.
 */
@RunWith(AndroidJUnit4::class)
class ItemOrdersEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { 2026 } }
    private val orders by lazy { FirestoreItemOrders(on.session, on.auth) }
    private var second: SecondPhone? = null
    private val phone2 get() = second ?: SecondPhone(on).also { second = it }
    private val shown = MutableStateFlow<OpenList>(OpenList.Loading)
    private val order = MutableStateFlow<OpenOrder?>(null)
    private var listId = ""
    private var ids = emptyList<String>()

    private val db get() = on.session.firestore()
    private val list get() = phone2.session.firestore().document("lists/$listId")
    private val hand get() = list.collection("order").document("hand")
    private val ownHand get() = db.document("lists/$listId/order/hand")

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        FirebaseEmulator.restoreProjectRules()
        second?.tearDown()
        on.tearDown()
    }

    /** [block] with Ann's list of the films "a", "b" and "c", sent, and Ann signed in on the second phone too. */
    private fun onAnnsList(block: suspend CoroutineScope.() -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            phone2.signIn("Ann")
            listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            ids = listOf("a", "b", "c").map { (items.add(listId, ItemFields(it)) as ItemAdd.Added).id }
            db.waitForPendingWrites().await()
            block()
            coroutineContext.cancelChildren()
        }

    private fun CoroutineScope.openList() = launch { items.open(listId).collect(shown) }

    private fun CoroutineScope.openOrder() = launch { orders.open(listId).collect { order.value = it } }

    private suspend fun until(test: (OpenList.Open) -> Boolean) =
        withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && test(it) } as OpenList.Open }

    private suspend fun untilOrder(test: (OpenOrder?) -> Boolean) = withTimeout(WAIT_MS) { order.first(test) }

    /** Till the names of the items in My order are [names]. */
    private suspend fun untilSorted(vararg names: String) {
        val open = until { it.items.size == ids.size }
        untilOrder { read ->
            read is OpenOrder.ByHand && read.order.sort(open.items).map { it.name } == names.toList()
        }
    }

    private suspend fun start() {
        val started = FieldValue.serverTimestamp()
        val document = mapOf("start" to ids.reversed().joinToString(""), "startedAt" to started, "placed" to NONE)
        phone2.session
            .firestore()
            .batch()
            .update(list, mapOf("sort" to ItemOrder.HAND.name, "updatedAt" to started))
            .set(hand, document)
            .commit()
            .await()
    }

    private suspend fun sort(sort: ItemOrder) =
        list.update(mapOf("sort" to sort.name, "updatedAt" to FieldValue.serverTimestamp())).await()

    private suspend fun move(id: String) = hand.update("placed.$id", "1").await()

    private suspend fun rename(name: String) {
        list.update(mapOf("name" to name, "updatedAt" to FieldValue.serverTimestamp())).await()
        until { it.list.name == name }
    }

    @Test
    fun another_phones_choice_and_move_arrive() =
        onAnnsList {
            openList()
            openOrder()
            untilOrder { it == OpenOrder.Today }

            start()

            until { it.list.sort == ItemOrder.HAND }
            untilSorted("c", "b", "a")
            move(ids.first())
            untilSorted("a", "c", "b")
        }

    @Test
    fun back_to_todays_order_ends_the_listener_of_the_document() =
        onAnnsList {
            start()
            openList()
            openOrder()
            untilSorted("c", "b", "a")

            sort(ItemOrder.KIND)
            untilOrder { it == OpenOrder.Today }
            move(ids.first())
            rename("Seen") // after the move on the same stream, so a listener left on would have it by now

            assertEquals(NONE, ownHand.get(Source.CACHE).await()["placed"])
        }

    @Test
    fun a_list_in_todays_order_reads_no_order_document() =
        onAnnsList {
            start()
            sort(ItemOrder.KIND)
            openList()
            openOrder()
            untilOrder { it == OpenOrder.Today }

            rename("Seen")

            val copy = runCatching { ownHand.get(Source.CACHE).await() }
            assertTrue("$copy", copy.exceptionOrNull() is FirebaseFirestoreException)
        }

    @Test
    fun offline_without_the_document_is_todays_order_and_the_document_arrives_later() =
        onAnnsList {
            openList()
            start()
            until { it.list.sort == ItemOrder.HAND }
            db.disableNetwork().await()
            assertEquals(OpenOrder.Loading, orders.open(listId).first()) // K13: the list waits for the document
            openOrder()
            untilOrder { it == OpenOrder.NoDocument }

            db.enableNetwork().await()
            untilSorted("c", "b", "a")
        }

    @Test
    fun a_denied_listen_of_the_document_is_todays_order() =
        onAnnsList {
            openList()
            start()
            until { it.list.sort == ItemOrder.HAND }
            FirebaseEmulator.loadSubcollectionsUnreadableRules()

            openOrder()

            untilOrder { it == OpenOrder.NoDocument }
        }

    @Test
    fun an_unsent_write_of_the_order_document_counts_as_unsent() =
        onAnnsList {
            start()
            openList()
            openOrder()
            untilSorted("c", "b", "a")
            db.waitForPendingWrites().await()
            db.disableNetwork().await()

            ownHand.update("placed.${ids.first()}", "1") // not awaited: offline, it stays unsent

            withTimeout(WAIT_MS) { on.session.updates().first { it } }
            db.enableNetwork().await()
            withTimeout(WAIT_MS) { on.session.updates().first { !it } }
        }

    @Test
    fun a_list_read_only_for_this_app_is_still_read_in_my_order() =
        onAnnsList {
            start()
            on.schemaVersion(listId, JSONObject().put("integerValue", "99"))
            openList()
            openOrder()

            until { !it.list.editable && it.list.sort == ItemOrder.HAND }
            untilSorted("c", "b", "a")
        }

    private companion object {
        const val WAIT_MS = 20_000L
        val NONE = emptyMap<String, String>()
    }
}
