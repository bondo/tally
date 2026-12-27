package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-270.5 ITEM-08.2 ITEM-08.6

/**
 * What the open list says of a list's order (M2-270.5), against the Auth and Firestore emulators (`ui` job) with the
 * project's rules: a new list is in today's order, one set to HAND reads as HAND, and an add is unconfirmed till the
 * server has set its time.
 */
@RunWith(AndroidJUnit4::class)
class ListSortEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { 2026 } }
    private val shown = MutableStateFlow<OpenList>(OpenList.Loading)

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private suspend fun until(test: (OpenList.Open) -> Boolean) =
        withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && test(it) } as OpenList.Open }

    @Test
    fun an_add_is_unconfirmed_till_the_server_has_set_its_time() =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            launch { items.open(listId).collect(shown) }
            assertEquals(ItemOrder.KIND, until { true }.list.sort)
            on.session
                .firestore()
                .waitForPendingWrites()
                .await()
            on.session
                .firestore()
                .disableNetwork()
                .await()

            val added = (items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id

            assertEquals(setOf(added), until { it.items.isNotEmpty() }.unconfirmed)
            on.session
                .firestore()
                .enableNetwork()
                .await()
            until { it.items.isNotEmpty() && it.unconfirmed.isEmpty() }
            coroutineContext.cancelChildren()
        }

    /** The start of My order is written as raw documents: [OrderChoiceEmulatorTest] tests the app's own write. */
    @Test
    fun a_list_set_to_hand_is_read_as_hand() =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            launch { items.open(listId).collect(shown) }
            until { true }
            val db = on.session.firestore()
            db.waitForPendingWrites().await()
            val list = db.document("lists/$listId")
            val now = FieldValue.serverTimestamp()
            val start = mapOf("start" to "", "startedAt" to now, "placed" to emptyMap<String, String>())

            db
                .batch()
                .update(list, mapOf("sort" to ItemOrder.HAND.name, "updatedAt" to now))
                .set(list.collection("order").document("hand"), start)
                .commit()
                .await()

            until { it.list.sort == ItemOrder.HAND }
            coroutineContext.cancelChildren()
        }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
