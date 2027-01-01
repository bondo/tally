package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.data.list.PassStep
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-40 AUTH-04.1

/**
 * M2-40 on the emulators (`ui` job) with the project's rules: [FirestoreAccountLists]' own-uid anonymise and own lists'
 * delete (PLAN 3.1 Account deletion). Ann owns Home, which Bob joins ([HouseholdsEmulatorTest]'s users). [pages] and
 * [steps] record the anonymise's pages and the deletes' [PassStep]s; [atPage] and [atStep] run there ([ProcessEnd]).
 */
@RunWith(AndroidJUnit4::class)
class AccountListsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private val pages = mutableListOf<Pair<String, List<String>>>()
    private var atPage: suspend (listId: String, itemIds: List<String>) -> Unit = { _, _ -> }
    private val steps = mutableListOf<PassStep>()
    private var atStep: suspend (PassStep) -> Unit = {}
    private val account by lazy {
        FirestoreAccountLists(
            on.session,
            on.auth,
            { listId, itemIds -> atPage(listId, itemIds.also { pages += listId to it }) },
            { atStep(it.also(steps::add)) },
        )
    }
    private val uid = mutableMapOf<String, String>()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        FirebaseEmulator.restoreProjectRules()
        on.tearDown()
    }

    private val db get() = on.session.firestore()

    private suspend fun synced() = db.waitForPendingWrites().await()

    /** Ann's household Home with Bob in it: its id; Ann is signed in at the end. */
    private suspend fun home(): String {
        uid["Ann"] = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        uid["Bob"] = on.signIn("Bob")
        assertEquals(Membership.Member(home), on.households.join(code))
        uid["Ann"] = on.signIn("Ann")
        return home
    }

    /** [name]'s new list, on the server, shared with [home] when set: its id. [name] is signed in at the end. */
    private suspend fun newList(
        name: String,
        home: String?,
    ): String {
        uid[name] = on.signIn(name)
        val id = (lists.create(ListKind.PLAIN, "$name's") as ListCreation.Created).id
        synced() // share reads the list from the server
        if (home != null) assertEquals(ListSharing.Done, lists.share(id))
        return id
    }

    /** Signs [name] in and adds [count] items to [listId]: their ids, once sent. */
    private suspend fun add(
        name: String,
        listId: String,
        count: Int,
    ): List<String> {
        uid[name] = on.signIn(name)
        on.read("lists/$listId") // into the copy, as an open list holds it
        return List(count) { (items.add(listId, ItemFields("$name $it")) as ItemAdd.Added).id }.also { synced() }
    }

    /** [block] with the rules off: another phone's write. */
    private suspend fun <T> rulesOff(block: suspend () -> T): T {
        FirebaseEmulator.loadAllowAllRules()
        try {
            return block()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** Updates [path] to [fields], or deletes it when null, past the rules: another phone's write. */
    private suspend fun seed(
        path: String,
        fields: Map<String, Any?>?,
    ) = rulesOff { (fields?.let { db.document(path).update(it) } ?: db.document(path).delete()).await() }

    /** Each item's `createdBy` and `updatedBy` on the server, by id, past the rules; none when the list is gone. */
    private fun stored(listId: String): Map<String, List<String?>> =
        EmulatorAdminReads.documents("lists/$listId/items").associate { item ->
            val fields = item.getJSONObject("fields")
            val uids = listOf("createdBy", "updatedBy").map { fields.optJSONObject(it)?.opt("stringValue") as String? }
            item.getString("name").substringAfterLast('/') to uids
        }

    /** Whether [listId] is on the server, read past the rules and the phone's Firestore. */
    private fun exists(listId: String) = EmulatorAdminReads.exists("lists/$listId")

    private fun assertGone(listId: String) {
        assertFalse(exists(listId))
        assertEquals(emptyMap<String, Any>(), stored(listId))
    }

    private fun both(name: String) = listOf(uid.getValue(name), uid.getValue(name))

    // trace: M2-76
    @Test
    fun theOwnUidGoesFromOtherPeoplesSharedListsInPagesOfFiveAndNothingElseChanges() =
        on.emulatorTest {
            val home = home()
            val anns = newList("Ann", home)
            val bobs = add("Bob", anns, 7)
            val (a1, a2) = add("Ann", anns, 2)
            seed("lists/$anns/items/$a1", mapOf("updatedBy" to uid["Bob"])) // Ann's, last changed by Bob
            seed("lists/$anns/items/${bobs[0]}", mapOf("updatedBy" to uid["Ann"])) // Bob's, last changed by Ann
            val bobsShared = newList("Bob", home)
            val bobsOwn = add("Bob", bobsShared, 1) + add("Ann", bobsShared, 1) // goes with his list (M2-24), kept here
            val before = on.read("lists/$anns/items/${bobs[1]}")
            on.signIn("Bob")
            assertTrue(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            val expected =
                mapOf(
                    a1 to listOf(uid["Ann"], null),
                    a2 to both("Ann"),
                    bobs[0] to listOf(null, uid["Ann"]),
                ) + bobs.drop(1).associateWith { listOf(null, null) }
            assertEquals(expected, stored(anns))
            assertEquals(listOf(anns to 5, anns to 3), pages.map { (id, page) -> id to page.size })
            assertEquals(bobsOwn.zip(listOf(both("Bob"), both("Ann"))).toMap(), stored(bobsShared))
            val after = on.read("lists/$anns/items/${bobs[1]}") // only the uids change: updatedAt stays
            assertEquals(before.getTimestamp("updatedAt"), after.getTimestamp("updatedAt"))
            assertEquals(both("Bob"), listOf(before["createdBy"], before["updatedBy"]))
            pages.clear()
            assertTrue(account.anonymiseOwnItems(uid.getValue("Bob"), home)) // a run again finds nothing
            assertTrue(pages.isEmpty())
        }

    // trace: M3-12.1.2
    @Test
    fun onADayThatIsOverForTheHistoriesNoListIsAnonymised() =
        on.emulatorTest {
            val home = home()
            val anns = newList("Ann", home)
            val (item) = add("Bob", anns, 1)
            on.session.historyBudget.end()
            assertFalse(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            assertEquals(mapOf(item to both("Bob")), stored(anns))
        }

    @Test
    fun aPageThatFailsBecauseAnItemChangedOrWentInBetweenIsQueriedAgainAndSent() =
        on.emulatorTest {
            val home = home()
            val anns = newList("Ann", home)
            val (b1, b2, b3) = add("Bob", anns, 3)
            val ann = uid.getValue("Ann")
            atPage = { _, page ->
                when (pages.size) { // 1: Ann's edit, the page is denied; 2: Ann's delete, NOT_FOUND or denied
                    1 -> seed("lists/$anns/items/$b1", mapOf("updatedBy" to ann))

                    2 -> seed("lists/$anns/items/$b2", null)

                    else -> assertEquals(setOf(b1, b3), page.toSet())
                }
            }
            assertTrue(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            assertEquals(3, pages.size)
            assertEquals(mapOf(b1 to listOf(null, ann), b3 to listOf(null, null)), stored(anns))
        }

    @Test
    fun aListUnsharedDuringItsPageIsDoneAndOneWhosePagesAreDeniedThreeTimesIsLeftAndBothAreTried() =
        on.emulatorTest {
            val home = home()
            // In the query's id order the list answering false comes first: a call that stops there skips the other.
            val (edited, unshared) = List(2) { newList("Ann", home) }.sorted()
            val (u1) = add("Bob", unshared, 1)
            val bobs = add("Bob", edited, 3)
            val ann = uid.getValue("Ann")
            atPage = { listId, _ ->
                if (listId == unshared) {
                    seed("lists/$unshared", mapOf("sharedWith" to null)) // Ann stops sharing it: no longer readable
                } else {
                    val pass = pages.count { it.first == edited } - 1 // each pass Ann edits another item
                    seed("lists/$edited/items/${bobs[pass]}", mapOf("updatedBy" to ann))
                }
            }
            assertFalse(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            assertEquals(listOf(1, 3), listOf(unshared, edited).map { id -> pages.count { it.first == id } })
            assertEquals(mapOf(u1 to both("Bob")), stored(unshared)) // left for the lazy anonymise (Q1 A)
            assertEquals(bobs.associateWith { listOf(uid.getValue("Bob"), ann) }, stored(edited))
            val later = newList("Ann", home) // unshared during its page and the only list that fails: the call is done
            val (l1) = add("Bob", later, 1)
            atPage = { listId, _ -> if (listId == later) seed("lists/$later", mapOf("sharedWith" to null)) }
            assertTrue(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            assertEquals(mapOf(l1 to both("Bob")), stored(later))
            assertEquals(bobs.associateWith { listOf(null, ann) }, stored(edited))
        }

    @Test
    fun aListFlaggedDeletingBeforeOrDuringTheAnonymiseIsNotAnonymisedButItsDeleteIsFinished() =
        on.emulatorTest {
            val home = home()
            val (flagged, flaggedLater, kept) = List(3) { newList("Ann", home) }
            for (id in listOf(flagged, flaggedLater, kept)) add("Bob", id, 6)
            add("Ann", flagged, 1)
            seed("lists/$flagged", mapOf("deleting" to true)) // Ann's delete, ended after its flag
            on.signIn("Bob")
            atPage = { listId, _ ->
                if (listId == flaggedLater) seed("lists/$flaggedLater", mapOf("deleting" to true)) // Ann's delete now
            }
            assertTrue(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            assertEquals(listOf(flaggedLater, kept, kept), pages.map { it.first }.sortedBy { it != flaggedLater })
            assertGone(flagged)
            assertGone(flaggedLater)
            assertEquals(List(6) { listOf(null, null) }, stored(kept).values.toList())
            assertEquals(2, steps.count { it == PassStep.READ }) // one finished pass each, no flag of its own
            assertFalse(PassStep.FLAG in steps)
        }

    @Test
    fun aRemovedMembersAnonymiseHasNothingItMayDoAndOfflineOrAsAnotherUserItWritesNothing() =
        on.emulatorTest {
            val home = home()
            val anns = newList("Ann", home)
            add("Bob", anns, 1)
            val bob = uid.getValue("Bob")
            db.disableNetwork().await()
            assertFalse(account.anonymiseOwnItems(bob, home)) // the server query fails at once: nothing queued
            assertEquals(OwnLists.Left, account.deleteOwnLists(bob))
            db.enableNetwork().await()
            assertFalse(account.anonymiseOwnItems(uid.getValue("Ann"), home)) // not the signed-in user
            on.signIn("Ann")
            on.removeMember(home, bob)
            on.signIn("Bob")
            assertTrue(account.anonymiseOwnItems(bob, home)) // denied: the lazy anonymise of Q1 A nulls it later
            assertEquals(both("Bob"), stored(anns).values.single())
            assertTrue(pages.isEmpty())
            on.auth.signOut()
            assertFalse(account.anonymiseOwnItems(bob, home))
            assertEquals(OwnLists.Left, account.deleteOwnLists(bob))
        }

    @Test
    fun everyOwnListGoesWithEveryItemOnItAndAFlaggedOneIsFinished() =
        on.emulatorTest {
            val home = home()
            val private = newList("Ann", null)
            add("Ann", private, 7)
            val shared = newList("Ann", home)
            add("Ann", shared, 1)
            add("Bob", shared, 2)
            val flagged = newList("Ann", null)
            add("Ann", flagged, 1)
            seed("lists/$flagged", mapOf("deleting" to true)) // a delete that ended after its flag
            val bobs = newList("Bob", home)
            val (b1) = add("Bob", bobs, 1)
            add("Ann", bobs, 1)
            on.signIn("Ann")
            assertEquals(OwnLists.Gone, withTimeout(WAIT_MS) { account.deleteOwnLists(uid.getValue("Ann")) })
            for (id in listOf(private, shared, flagged)) assertGone(id)
            assertTrue(exists(bobs)) // another member's list stays, with Ann's item (her anonymise is M2-24's step)
            assertEquals(both("Bob"), stored(bobs).getValue(b1))
            assertEquals(2, steps.count { it == PassStep.FLAG }) // the flagged one is not flagged again
            assertEquals(3, steps.count { it == PassStep.READ })
            steps.clear()
            assertEquals(OwnLists.Gone, account.deleteOwnLists(uid.getValue("Ann"))) // a run again finds nothing
            assertTrue(steps.isEmpty())
            val (denied, deleted) = List(2) { newList("Ann", null) }.sorted() // the one that fails first (id order)
            seed("lists/$denied", mapOf("itemCount" to "x")) // the rules deny its flag (listInts): it ends Failed
            assertEquals(OwnLists.Left, account.deleteOwnLists(uid.getValue("Ann")))
            assertEquals(listOf(true, false), listOf(exists(denied), exists(deleted)))
        }

    @Test
    fun aRunAgainAfterAProcessThatEndedAfterTheFlagOrAPageFinishesTheDelete() =
        on.emulatorTest {
            val first = newList("Ann", null)
            add("Ann", first, 7)
            val second = newList("Ann", null)
            add("Ann", second, 7)
            for (at in listOf(PassStep.FLAG, PassStep.PAGE)) {
                atStep = { if (it == at) throw ProcessEnd() }
                val ended = runCatching { account.deleteOwnLists(uid.getValue("Ann")) }.exceptionOrNull()
                assertTrue("$ended", ended is ProcessEnd)
                atStep = {}
                assertEquals(listOf(true, true), listOf(exists(first), exists(second))) // both still there
            }
            assertEquals(OwnLists.Gone, withTimeout(WAIT_MS) { account.deleteOwnLists(uid.getValue("Ann")) })
            assertGone(first)
            assertGone(second)
            assertEquals(2, steps.count { it == PassStep.FLAG }) // each list flagged once over the three runs
        }

    // trace: M3-12.1.3.1 AUTH-04.1
    @Test
    fun anOwnListThatGoesJustBeforeItsFlagLandsIsDeletedToo() =
        on.emulatorTest {
            val (first, second) = List(2) { newList("Ann", null) }.sorted() // in the query's order
            atStep = {
                if (it == PassStep.FLAG && steps.size == 1) {
                    on.deleteAsTheResume(second)
                    FirebaseEmulator.loadAllowAllRules() // else the flag is denied, not NOT_FOUND
                }
            }
            assertEquals(OwnLists.Gone, withTimeout(WAIT_MS) { account.deleteOwnLists(uid.getValue("Ann")) })
            for (id in listOf(first, second)) assertGone(id)
            // Both flags go before the first pass (M3-13.3.1); no pass over the second.
            assertEquals(listOf(PassStep.FLAG, PassStep.FLAG, PassStep.READ), steps)
        }

    // trace: M2-142
    @Test
    fun aCallDoesNotGoOnFromItsListQueryWhileTheServerHasNotTakenAWriteThisPhoneQueued() =
        on.emulatorTest {
            val home = home()
            val bobsOwn = newList("Bob", null) // not shared: the anonymise's query does not return it
            on.read("lists/$bobsOwn") // into the copy, as an open list holds it
            db.disableNetwork().await()
            assertTrue(items.add(bobsOwn, ItemFields("Offline")) is ItemAdd.Added)
            // The list query comes first: offline the call fails at once, also with a write queued.
            assertFalse(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            db.enableNetwork().await()
            synced()
            val call =
                HeldDocument("lists/$bobsOwn").use {
                    assertTrue(items.add(bobsOwn, ItemFields("Queued")) is ItemAdd.Added) // the server holds its batch
                    val call = async { account.anonymiseOwnItems(uid.getValue("Bob"), home) }
                    // The call's own query, answered here too: from now on only the queued write is left to wait for.
                    db
                        .collection("lists")
                        .whereEqualTo("sharedWith", home)
                        .get(Source.SERVER)
                        .await()
                    delay(HELD_MS)
                    assertFalse(call.isCompleted)
                    call
                }
            assertTrue(withTimeout(WAIT_MS) { call.await() })
        }

    /** A process that ends at a page or a [PassStep]. */
    private class ProcessEnd : RuntimeException("the process ends here")

    private companion object {
        const val WAIT_MS = 20_000L
        const val HELD_MS = 3_000L
    }
}
