package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.account.FirestoreAccountLists
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-372.4

/**
 * M2-372.4 (RA-03) on the emulators: the phone has too little space left, by
 * [dk.bjarkebjarke.tally.data.TestSessions.freeSpace], when a list's delete goes on or the list steps of an account
 * deletion run. Each stops before it asks the server and before each flag and page, and a run with room does the rest.
 */
@RunWith(AndroidJUnit4::class)
class FullPhoneDeletesEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val steps = mutableListOf<PassStep>()
    private val pages = mutableListOf<List<String>>()

    /** The step of a delete, and the number of the page of the anonymise, at which the space runs out. */
    private var fullAtStep: PassStep? = null
    private var fullAtPage = 0

    /** Another phone's change, once a delete has read its items and before each page of the anonymise. */
    private var meanwhile: () -> Unit = {}

    /** How often a start asked for the household, which starts a listener. */
    private var asked = 0
    private val membership =
        object : CurrentMembership {
            override fun current() = FirestoreCurrentMembership(on.session, on.auth).current().also { asked++ }
        }
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, membership, afterStep = ::atStep)
    }
    private val account by lazy {
        FirestoreAccountLists(on.session, on.auth, { _, page -> atPage(page) }, ::atStep)
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    private fun atStep(step: PassStep) {
        steps += step
        if (step == PassStep.READ) meanwhile()
        if (step == fullAtStep) room(looks = 0)
    }

    private fun atPage(page: List<String>) {
        pages += page
        meanwhile()
        if (pages.size == fullAtPage) room(looks = 0)
    }

    /** Room for the next [looks] looks at the free space, and then too little by one byte; with none given, for all. */
    private fun room(looks: Int = Int.MAX_VALUE) {
        var left = looks
        on.sessions.freeSpace = { if (left-- > 0) FreeSpace.LEAST else FreeSpace.LEAST - 1 }
    }

    /** The signed-in user's new list with [count] items, on the server. */
    private suspend fun listWith(count: Int): String {
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        add(id, count)
        return id
    }

    private suspend fun add(
        listId: String,
        count: Int,
    ) {
        val items = FirestoreItems(on.session, on.auth)
        repeat(count) { assertTrue(items.add(listId, ItemFields("Film $it")) is ItemAdd.Added) }
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()
    }

    /** Bob, who is signed in, the household Home, and Ann's list shared with it, on which he has 7 items. */
    private suspend fun HouseholdsEmulatorFixture.bobsItemsOnAnnsList(): Triple<String, String, String> {
        signIn("Ann")
        val home = member(households.create("Home"))
        val code = checkNotNull(households.inviteCode(home))
        val bob = signIn("Bob")
        assertEquals(Membership.Member(home), households.join(code))
        signIn("Ann")
        val id = listWith(0)
        assertEquals(ListSharing.Done, lists.share(id))
        signIn("Bob")
        read("lists/$id") // into the copy, as an open list holds it
        add(id, 7)
        return Triple(bob, home, id)
    }

    private fun itemsLeft(listId: String) = EmulatorAdminReads.ids("lists/$listId/items").size

    private fun assertGone(listId: String) {
        assertFalse(EmulatorAdminReads.exists("lists/$listId"))
        assertEquals(0, itemsLeft(listId))
    }

    @Test
    fun aDeleteStopsBeforeItsReadsAndBeforeEachPageAndIsEndedAtAStartWithRoom() =
        fixture {
            signIn("Ann")
            val id = listWith(7)
            fullAtStep = PassStep.FLAG
            assertEquals(ListDeletion.Left, lists.delete(id))
            assertEquals(listOf(PassStep.FLAG), steps) // the list and its items were not read
            assertEquals(FinishedDeletes(emptyMap(), answered = false), lists.finishDeletes()) // nor asked for
            assertEquals(0, asked)
            room(looks = 1) // the start's, not its query's
            assertEquals(FinishedDeletes(emptyMap(), answered = false), lists.finishDeletes())
            // before the first page, between two, and before the list itself
            for ((at, left) in listOf(PassStep.READ to 7, PassStep.PAGE to 2, PassStep.PAGE to 0)) {
                fullAtStep = at
                room()
                assertEquals(FinishedDeletes(mapOf(id to ListDeletion.Left), answered = true), lists.finishDeletes())
                assertEquals(left, itemsLeft(id))
                assertEquals(true, read("lists/$id")["deleting"])
            }
            fullAtStep = null
            room()
            assertEquals(FinishedDeletes(mapOf(id to ListDeletion.Deleted), answered = true), lists.finishDeletes())
            assertGone(id)
        }

    @Test
    fun theOwnListsOfAnAccountStayUntilThereIsRoomForTheFlagAndForEachPage() =
        fixture {
            val ann = signIn("Ann")
            val id = listWith(7)
            room(looks = 0)
            assertEquals(OwnLists.Left, account.deleteOwnLists(ann))
            assertEquals(emptyList<PassStep>(), steps) // the lists were not asked for
            room(looks = 1) // the query's, not the flag's
            assertEquals(OwnLists.Left, account.deleteOwnLists(ann))
            session.firestore().waitForPendingWrites().await()
            assertNull(read("lists/$id")["deleting"])
            for ((at, left) in listOf(PassStep.FLAG to 7, PassStep.PAGE to 2)) { // a flagged list is gone on with
                fullAtStep = at
                room()
                assertEquals(OwnLists.Left, account.deleteOwnLists(ann))
                assertEquals(left, itemsLeft(id))
                assertEquals(true, read("lists/$id")["deleting"])
            }
            fullAtStep = null
            room()
            assertEquals(OwnLists.Gone, account.deleteOwnLists(ann))
            assertGone(id)
        }

    @Test
    fun theOwnUidOnOthersItemsStaysUntilThereIsRoomForEachPage() =
        fixture {
            val (bob, home, id) = bobsItemsOnAnnsList()

            fun bobs() =
                EmulatorAdminReads.documents("lists/$id/items").count {
                    it.getJSONObject("fields").getJSONObject("createdBy").optString("stringValue") == bob
                }
            for (looks in 0..1) { // none, and the list query's: the items are not asked for
                room(looks)
                assertFalse(account.anonymiseOwnItems(bob, home))
                assertEquals(emptyList<List<String>>(), pages)
            }
            for ((page, left) in listOf(1 to 7, 2 to 2)) { // before the first page, and between two
                pages.clear()
                fullAtPage = page
                room()
                assertFalse(account.anonymiseOwnItems(bob, home))
                assertEquals(left, bobs())
            }
            fullAtPage = 0
            room()
            assertTrue(account.anonymiseOwnItems(bob, home))
            assertEquals(0, bobs())
        }

    /** Its page is denied; read again with room, it is not there, which counts as done. */
    @Test
    fun aListDeletedElsewhereMeanwhileIsNotReadAgainOnAFullPhone() =
        fixture {
            val ann = signIn("Ann")
            val own = listWith(1)
            meanwhile = {
                deleteAsTheResume(own)
                room(looks = 1) // the page's
            }
            assertEquals(OwnLists.Left, account.deleteOwnLists(ann))
            assertEquals(listOf(PassStep.FLAG, PassStep.READ), steps)
        }

    @Test
    fun aListOfOthersDeletedMeanwhileIsNotReadAgainOnAFullPhone() =
        fixture {
            val (bob, home, id) = bobsItemsOnAnnsList()
            meanwhile = {
                deleteAsTheResume(id)
                room(looks = 1) // the page's
            }
            assertFalse(account.anonymiseOwnItems(bob, home))
            assertEquals(1, pages.size)
        }
}
