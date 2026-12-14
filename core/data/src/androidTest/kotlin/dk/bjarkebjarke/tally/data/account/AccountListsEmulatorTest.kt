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
import dk.bjarkebjarke.tally.data.list.item
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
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
 * M2-40 against the Auth and Firestore emulators (`ui` job) with the project's rules: the AUTH-04 list calls of
 * [FirestoreAccountLists] (PLAN 3.1 Account deletion), which no deletion calls yet (M2-24). The own-uid anonymise nulls
 * the caller's uid on other people's lists shared with the household, in pages, and finishes the delete of a list
 * flagged `deleting` instead; the own lists' delete removes every list the caller created, with every item on it, and a
 * run again after a process that ended at any step finishes it. Ann owns the household Home, which Bob joins; the
 * users are [HouseholdsEmulatorTest]'s. [pages] records the anonymise's pages (list and item ids) and [steps] the
 * list deletes' [PassStep]s; [atPage] and [atStep] run there, and a [ProcessEnd] thrown there ends the process there.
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

    /** Ticks [itemId] as [name], so its `updatedBy` is theirs. */
    private suspend fun tick(
        name: String,
        listId: String,
        itemId: String,
    ) {
        uid[name] = on.signIn(name)
        on.read("lists/$listId")
        val item = checkNotNull(item(on.read("lists/$listId/items/$itemId")))
        assertEquals(ItemSave.Saved, items.save(listId, item, ItemFields(item.name), true))
        synced()
    }

    /** [block] with the rules off: another phone's write, or a read of what the server holds. */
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
    private suspend fun stored(listId: String): Map<String, List<String?>> =
        rulesOff {
            db.collection("lists/$listId/items").get(Source.SERVER).await().associate {
                it.id to listOf(it.getString("createdBy"), it.getString("updatedBy"))
            }
        }

    /** Whether [listId] is on the server, read past the rules. */
    private suspend fun exists(listId: String) = rulesOff { on.read("lists/$listId").exists() }

    private suspend fun assertGone(listId: String) {
        assertFalse(exists(listId))
        assertEquals(emptyMap<String, Any>(), stored(listId))
    }

    private fun both(name: String) = listOf(uid.getValue(name), uid.getValue(name))

    @Test
    fun theOwnUidGoesFromOtherPeoplesSharedListsInPagesOfFiveAndNothingElseChanges() =
        on.emulatorTest {
            val home = home()
            val anns = newList("Ann", home)
            val bobs = add("Bob", anns, 7)
            val (a1, a2) = add("Ann", anns, 2)
            tick("Bob", anns, a1) // Ann's, last changed by Bob
            tick("Ann", anns, bobs[0]) // Bob's, last changed by Ann
            val bobsShared = newList("Bob", home)
            val bobsOwn = add("Bob", bobsShared, 1) + add("Ann", bobsShared, 1) // goes with his list (M2-24), kept here
            val before = on.read("lists/$anns/items/${bobs[1]}")
            on.signIn("Bob")
            val result = withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) }
            assertTrue(result)
            val (ann, bob) = listOf(uid.getValue("Ann"), uid.getValue("Bob"))
            val expected =
                mapOf(
                    a1 to listOf(ann, null),
                    a2 to both("Ann"),
                    bobs[0] to listOf(null, ann),
                ) + bobs.drop(1).associateWith { listOf(null, null) }
            assertEquals(expected, stored(anns))
            assertEquals(listOf(anns to 5, anns to 3), pages.map { (id, page) -> id to page.size })
            assertEquals(bobsOwn.zip(listOf(both("Bob"), both("Ann"))).toMap(), stored(bobsShared))
            val after = on.read("lists/$anns/items/${bobs[1]}") // only the uids change: updatedAt and have stay
            assertEquals(before.getTimestamp("updatedAt"), after.getTimestamp("updatedAt"))
            assertEquals(before.getBoolean("have"), after.getBoolean("have"))
            assertEquals(listOf(bob, bob), listOf(before["createdBy"], before["updatedBy"]))
            pages.clear()
            assertTrue(account.anonymiseOwnItems(bob, home)) // a run again finds nothing
            assertTrue(pages.isEmpty())
        }

    @Test
    fun aPageThatFailsBecauseAnItemChangedOrWentInBetweenIsQueriedAgainAndSent() =
        on.emulatorTest {
            val home = home()
            val anns = newList("Ann", home)
            val (b1, b2, b3) = add("Bob", anns, 3)
            on.signIn("Bob")
            val ann = uid.getValue("Ann")
            atPage = { _, page ->
                when (pages.size) {
                    1 -> seed("lists/$anns/items/$b1", mapOf("updatedBy" to ann))

                    // Ann's edit: denied
                    2 -> seed("lists/$anns/items/$b2", null)

                    // Ann's delete: NOT_FOUND
                    else -> assertEquals(setOf(b1, b3), page.toSet())
                }
            }
            assertTrue(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            assertEquals(3, pages.size)
            val nulled = listOf(null, null)
            assertEquals(mapOf(b1 to listOf(null, ann), b3 to nulled), stored(anns))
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
            val nulled = listOf(null, null)
            assertEquals(List(6) { nulled }, stored(kept).values.toList())
            assertEquals(2, steps.count { it == PassStep.READ }) // one finished pass each, no flag of its own
            assertFalse(PassStep.FLAG in steps)
        }

    @Test
    fun aRemovedMembersAnonymiseHasNothingItMayDoAndOfflineOrAsAnotherUserItWritesNothing() =
        on.emulatorTest {
            val home = home()
            val anns = newList("Ann", home)
            add("Bob", anns, 1)
            on.signIn("Bob")
            val bob = uid.getValue("Bob")
            db.disableNetwork().await()
            assertFalse(account.anonymiseOwnItems(bob, home)) // the server query fails at once: nothing queued
            assertFalse(account.deleteOwnLists(bob))
            db.enableNetwork().await()
            assertFalse(account.anonymiseOwnItems(uid.getValue("Ann"), home)) // not the signed-in user
            assertFalse(account.deleteOwnLists(uid.getValue("Ann")))
            on.signIn("Ann")
            on.removeMember(home, bob)
            on.signIn("Bob")
            assertTrue(account.anonymiseOwnItems(bob, home)) // denied: the lazy anonymise of Q1 A nulls it later
            assertEquals(both("Bob"), stored(anns).values.single())
            assertTrue(pages.isEmpty())
            on.auth.signOut()
            assertFalse(account.anonymiseOwnItems(bob, home))
            assertFalse(account.deleteOwnLists(bob))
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
            assertTrue(withTimeout(WAIT_MS) { account.deleteOwnLists(uid.getValue("Ann")) })
            for (id in listOf(private, shared, flagged)) assertGone(id)
            assertTrue(exists(bobs)) // another member's list stays, with Ann's item (her anonymise is M2-24's step)
            assertEquals(both("Bob"), stored(bobs).getValue(b1))
            assertEquals(2, steps.count { it == PassStep.FLAG }) // the flagged one is not flagged again
            assertEquals(3, steps.count { it == PassStep.READ })
            steps.clear()
            assertTrue(account.deleteOwnLists(uid.getValue("Ann"))) // a run again finds nothing
            assertTrue(steps.isEmpty())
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
                assertEquals(
                    2,
                    rulesOff {
                        db
                            .collection("lists")
                            .get(Source.SERVER)
                            .await()
                            .size()
                    },
                )
            }
            assertTrue(withTimeout(WAIT_MS) { account.deleteOwnLists(uid.getValue("Ann")) })
            assertGone(first)
            assertGone(second)
        }

    /** A process that ends at a page or a [PassStep]. */
    private class ProcessEnd : RuntimeException("the process ends here")

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
