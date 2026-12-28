package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.list.PassStep.FLAG
import dk.bjarkebjarke.tally.data.list.PassStep.PAGE
import dk.bjarkebjarke.tally.data.list.PassStep.READ
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-12.1.1 ITEM-06.10

/**
 * A list's delete and its history (M3.md H11, H13) on the emulators (`ui` job) with the project's rules. A list without
 * one is deleted as before; the logs of the others are M3-12.1.3's. [steps] records the pass's [PassStep]s.
 */
@RunWith(AndroidJUnit4::class)
class HistoryDeleteEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val steps = mutableListOf<PassStep>()
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) { steps += it }
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's household Home with Bob in it; Ann is signed in at the end. */
    private suspend fun homeWithBob() {
        on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        on.signIn("Bob")
        assertEquals(Membership.Member(home), on.households.join(code))
        on.signIn("Ann")
    }

    /** Ann's new list with one item, on the server. */
    private suspend fun newList(): String {
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        FirestoreItems(on.session, on.auth).add(id, ItemFields("Milk"))
        assertTrue(on.session.awaitPendingWrites())
        return id
    }

    /** The list and its items into this phone's copy, as the open list's listeners do. */
    private suspend fun openOnThisPhone(listId: String) {
        on.read("lists/$listId")
        on.session
            .firestore()
            .collection("lists/$listId/items")
            .get(Source.SERVER)
            .await()
    }

    /** Neither [listId] nor an item or a log of it is on the server, read past the rules. */
    private fun assertGone(listId: String) {
        val below = listOf("items", "history").flatMap { EmulatorAdminReads.ids("lists/$listId/$it") }
        assertEquals(false to emptyList<String>(), EmulatorAdminReads.exists("lists/$listId") to below)
    }

    @Test
    fun aListWithoutAHistoryIsSharedAndDeletedAsBeforeAlsoByAMember() =
        on.emulatorTest {
            homeWithBob()
            val (anns, bobs) = List(2) { newList() }
            for (id in listOf(anns, bobs)) assertEquals(ListSharing.Done, lists.share(id))

            assertEquals(ListDeletion.Deleted, lists.delete(anns))
            on.signIn("Bob")
            openOnThisPhone(bobs)
            assertEquals(ListDeletion.Deleted, lists.delete(bobs))

            assertEquals(List(2) { listOf(FLAG, READ, PAGE) }.flatten(), steps)
            for (id in listOf(anns, bobs)) assertGone(id)
        }
}
