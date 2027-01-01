package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.account.FirestoreAccountLists
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-270.7 ITEM-08.14

/**
 * A deleted list takes its order document along (M2.md K19, K20), against the Auth and Firestore emulators (`ui` job)
 * with the project's rules. What is left is read past the rules: under a deleted list nobody can read it. [steps]
 * records the pass's [PassStep]s; [atStep] runs there, and a [ProcessEnd] thrown there ends the process.
 */
@RunWith(AndroidJUnit4::class)
class ListOrderDeleteEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val steps = mutableListOf<PassStep>()
    private var atStep: suspend (PassStep) -> Unit = {}
    private val after: suspend (PassStep) -> Unit = { atStep(it.also(steps::add)) }
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), afterStep = after)
    }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private var phone: SecondPhone? = null
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        phone?.tearDown()
        on.tearDown()
    }

    /** The signed-in user's new list with [count] items, on the server, in My order when [ordered]: its id. */
    private suspend fun newList(
        count: Int,
        ordered: Boolean = true,
    ): String {
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        val added = List(count) { (items.add(id, ItemFields("Film $it")) as ItemAdd.Added).id }
        db.waitForPendingWrites().await()
        if (ordered) startOrder(db, id, added)
        assertEquals(ordered, EmulatorAdminReads.exists(orderPath(id)))
        return id
    }

    /** Ann's household Home with Bob in it; Ann is signed in at the end. */
    private suspend fun homeWithBob() {
        on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        on.signIn("Bob")
        on.households.join(code)
        on.signIn("Ann")
    }

    /** Whether the list, any item of it and its order are on the server. */
    private fun left(listId: String) =
        listOf(
            EmulatorAdminReads.exists("lists/$listId"),
            EmulatorAdminReads.ids("lists/$listId/items").isNotEmpty(),
            EmulatorAdminReads.exists(orderPath(listId)),
        )

    private fun assertGone(listId: String) = assertEquals(List(3) { false }, left(listId))

    @Test
    fun aListInMyOrderIsDeletedWithItsOrderAlsoWithoutItemsAndWhenTodaysOrderWasChosenAgain() =
        on.emulatorTest {
            on.signIn("Ann")
            val hand = newList(7)
            val empty = newList(0)
            val back = newList(1)
            db.document("lists/$back").update(ListPayloads.sort(ItemOrder.KIND.name).toFirestore()).await()

            for (id in listOf(hand, empty, back)) {
                assertEquals(ListDeletion.Deleted, lists.delete(id))
                assertGone(id)
            }
        }

    /** The rules never let such a document in; here it shows whether the pass asked for its delete. */
    @Test
    fun aListThatNeverHadAnOrderSendsNoDeleteOfOne() =
        on.emulatorTest {
            on.signIn("Ann")
            val id = newList(1, ordered = false)
            EmulatorRest.seedFields(orderPath(id), mapOf("start" to ""))

            assertEquals(ListDeletion.Deleted, lists.delete(id))

            assertEquals(listOf(false, false, true), left(id))
        }

    @Test
    fun anOrderStartedOnAnotherPhoneGoesThoughThisPhonesCopyHasNoneOfIt() =
        on.emulatorTest {
            on.signIn("Ann")
            val id = newList(1, ordered = false)
            val phone2 = SecondPhone(on).also { phone = it }
            phone2.signIn("Ann")
            startOrder(phone2.session.firestore(), id)
            val copy = db.document("lists/$id").get(Source.CACHE).await()
            assertFalse("the copy knows of the order", copy.contains("sort"))

            assertEquals(ListDeletion.Deleted, lists.delete(id))

            assertGone(id)
        }

    @Test
    fun aDeleteEndedBetweenItsPagesIsFinishedWithTheOrderAtTheNextStart() =
        on.emulatorTest {
            on.signIn("Ann")
            endedBetweenThePages(newList(7))
        }

    @Test
    fun aMemberDeletesAListWithItsOrderAndFinishesOneAtTheirNextStart() =
        on.emulatorTest {
            homeWithBob()
            val (deleted, ended) = List(2) { newList(7).also { id -> assertEquals(ListSharing.Done, lists.share(id)) } }
            on.signIn("Bob")
            for (id in listOf(deleted, ended)) on.read("lists/$id") // into Bob's copy, as the open list's listeners do
            for (id in listOf(deleted, ended)) db.collection("lists/$id/items").get(Source.SERVER).await()

            assertEquals(ListDeletion.Deleted, lists.delete(deleted))

            assertGone(deleted)
            endedBetweenThePages(ended)
        }

    /** The signed-in user's delete of [listId] ends after its first page; their next start finishes it. */
    private suspend fun endedBetweenThePages(listId: String) {
        atStep = { if (it == PassStep.PAGE) throw ProcessEnd() }
        val end = runCatching { lists.delete(listId) }.exceptionOrNull()
        assertTrue("$end", end is ProcessEnd)
        atStep = {}
        assertEquals(List(3) { true }, left(listId)) // the order goes with the list, not before it

        val finished = FinishedDeletes(mapOf(listId to ListDeletion.Deleted), answered = true)
        assertEquals(finished, lists.finishDeletes())

        assertGone(listId)
    }

    @Test
    fun aListAnotherPhoneDeletedWithItsOrderBeforeTheLastStepEndsAsDeleted() =
        on.emulatorTest {
            on.signIn("Ann")
            val id = newList(5)
            atStep = {
                if (it == PassStep.PAGE) {
                    val paths = listOf(orderPath(id), "lists/$id")
                    val deletes = paths.map { path -> JSONObject().put("delete", EmulatorRest.document(path)) }
                    EmulatorRest.commitAsAdmin(*deletes.toTypedArray())
                }
            }

            assertEquals(ListDeletion.Deleted, lists.delete(id))

            assertEquals(listOf(PassStep.FLAG, PassStep.READ, PassStep.PAGE), steps) // no retry
            assertGone(id)
        }

    @Test
    fun anAccountDeletionTakesTheOrdersOfTheOwnListsAlsoOfOneFlaggedBefore() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val own = newList(1)
            val flagged = newList(6)
            db.document("lists/$flagged").update(ListPayloads.deleting().toFirestore()).await()
            val account = FirestoreAccountLists(on.session, on.auth, { _, _ -> }, after)

            assertEquals(OwnLists.Gone, account.deleteOwnLists(ann))

            assertGone(own)
            assertGone(flagged)
        }

    /** A process that ends at a [PassStep]. */
    private class ProcessEnd : RuntimeException("the process ends here")
}
