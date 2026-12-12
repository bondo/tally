package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-25 HH-05.3

/**
 * M2-25 against the Auth and Firestore emulators (`ui` job) with the project's rules: [FirestoreFormerMembers] nulls
 * the uids of former members on a list's items (M2.md L6, Q1 A; PLAN 3.1 Items, 3.2) after a removal, a leave and a
 * stop sharing, and keeps a current member's and the creator's; the members come from the server, never the phone's
 * copy; a page that fails because an item changed or went in between is read again and sent once more. Ann owns
 * the household Home, which Bob, Cat and Dan join, and her list is shared with it; the users are
 * [HouseholdsEmulatorTest]'s.
 */
@RunWith(AndroidJUnit4::class)
class FormerMembersEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private val uid = mutableMapOf<String, String>()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's household with Bob, Cat and Dan as members, and Ann's list shared with it: the two ids. */
    private suspend fun home(): Pair<String, String> {
        uid["Ann"] = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val codes = List(3) { checkNotNull(on.households.inviteCode(home)) }
        val listId = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        synced()
        withRulesOff {
            on.session
                .firestore()
                .document("lists/$listId")
                .update("sharedWith", home)
                .await()
        }
        for ((name, code) in listOf("Bob", "Cat", "Dan").zip(codes)) {
            uid[name] = on.signIn(name)
            assertEquals(Membership.Member(home), on.households.join(code))
        }
        return home to listId
    }

    /** [block] with the rules off: what another flow (Share list) or another phone writes. */
    private suspend fun withRulesOff(block: suspend () -> Unit) {
        FirebaseEmulator.loadAllowAllRules()
        try {
            block()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** Signs [name] in and adds [names] to [listId] (in the copy, as an open list holds it): their ids, once sent. */
    private suspend fun add(
        name: String,
        listId: String,
        vararg names: String,
    ): List<String> {
        on.signIn(name)
        on.read("lists/$listId")
        return names.map { (items.add(listId, ItemFields(it)) as ItemAdd.Added).id }.also { synced() }
    }

    /** Ticks [id] as the signed-in user, so its `updatedBy` is theirs. */
    private suspend fun tick(
        listId: String,
        id: String,
    ) {
        on.read("lists/$listId")
        val item = checkNotNull(item(on.read("lists/$listId/items/$id")))
        assertEquals(ItemSave.Saved, items.save(listId, item, ItemFields(item.name), true))
        synced()
    }

    /** [listId]'s list and items as the signed-in user reads them from the server: the open list's first snapshot. */
    private suspend fun read(listId: String): Pair<TallyList, List<ListItem>> =
        checkNotNull(ListDocs.toList(on.read("lists/$listId"))) to
            on.session
                .firestore()
                .collection("lists/$listId/items")
                .get(Source.SERVER)
                .await()
                .mapNotNull(::item)

    /** Anonymises [read] as the signed-in user; [beforePage] as [FirestoreFormerMembers]'. */
    private suspend fun anonymise(
        read: Pair<TallyList, List<ListItem>>,
        beforePage: suspend () -> Unit = {},
    ) = withTimeout(
        WAIT_MS,
    ) { FirestoreFormerMembers(on.session, on.auth, beforePage).anonymise(read.first, read.second) }

    /** Each item's `createdBy` and `updatedBy` on the server, by id. */
    private suspend fun stored(listId: String): Map<String, List<String?>> =
        on.session
            .firestore()
            .collection("lists/$listId/items")
            .get(Source.SERVER)
            .await()
            .associate { it.id to listOf(it.getString("createdBy"), it.getString("updatedBy")) }

    private suspend fun synced() =
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()

    @Test
    fun aRemovedMembersAndALeaversUidsGoAndACurrentMembersAndTheCreatorsStay() =
        on.emulatorTest {
            val (home, listId) = home()
            val (a1) = add("Ann", listId, "A1")
            val bobs = add("Bob", listId, "B1", "B2", "B3", "B4") // with C1 and D1: more than a page of 3
            val (d1) = add("Dan", listId, "D1")
            tick(listId, bobs[0])
            val (c1) = add("Cat", listId, "C1")
            tick(listId, d1)
            on.signIn("Ann")
            val before = on.read("lists/$listId/items/${bobs[0]}").getTimestamp("updatedAt")
            on.removeMember(home, uid.getValue("Bob"))
            on.signIn("Cat")
            assertEquals(Leaving.Left, on.households.leave(home))

            on.signIn("Dan") // any member who opens the list
            anonymise(read(listId))
            synced()
            val (ann, dan) = listOf(uid.getValue("Ann"), uid.getValue("Dan"))
            val expected =
                mapOf(
                    a1 to listOf(ann, ann), // the creator's
                    bobs[0] to listOf(null, dan), // a removed member's, ticked by a current one
                    c1 to listOf(null, null), // a leaver's
                    d1 to listOf(dan, null), // a current member's, ticked by the leaver
                ) + bobs.drop(1).associateWith { listOf(null, null) }
            assertEquals(expected, stored(listId))
            // updatedAt stays, so the anonymise never wins over an edit (PLAN 3.2)
            assertEquals(before, on.read("lists/$listId/items/${bobs[0]}").getTimestamp("updatedAt"))
        }

    @Test
    fun afterAStopSharingEveryUidButTheCreatorsGoesAlsoACurrentHouseholdMembers() =
        on.emulatorTest {
            val (_, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            val (a1) = add("Ann", listId, "A1")
            tick(listId, b1)
            withRulesOff {
                on.session
                    .firestore()
                    .document("lists/$listId")
                    .update("sharedWith", null)
                    .await()
            }
            anonymise(read(listId))
            synced()
            val ann = uid.getValue("Ann")
            assertEquals(mapOf(a1 to listOf(ann, ann), b1 to listOf(null, ann)), stored(listId)) // Bob is in Home
        }

    @Test
    fun theMembersComeFromTheServerSoOfflineNothingIsNulled() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val read = read(listId)
            on.members(home) // the copy holds the members, without Bob
            val db = on.session.firestore()
            db.disableNetwork().await()
            anonymise(read)
            db.enableNetwork().await()
            synced()
            assertEquals(mapOf(b1 to List(2) { uid.getValue("Bob") }), stored(listId))
        }

    @Test
    fun aPageDeniedBecauseAnItemChangedInBetweenIsReadAgainAndSentOnce() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val dan = uid.getValue("Dan")
            var pages = 0
            anonymise(read(listId)) {
                if (pages++ == 0) { // Dan's rename on another phone, after the read: updatedBy is a member's
                    withRulesOff {
                        on.session
                            .firestore()
                            .document("lists/$listId/items/$b1")
                            .update("name", "Dune", "updatedBy", dan)
                            .await()
                    }
                }
            }
            assertEquals(2, pages) // the denied page and the one after the second read
            assertEquals(mapOf(b1 to listOf(null, dan)), stored(listId))
            assertEquals("Dune", on.read("lists/$listId/items/$b1").getString("name")) // the edit stays
        }

    @Test
    fun aPageThatFailsBecauseAnItemWentInBetweenIsReadAgainAndSentOnce() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1, b2) = add("Bob", listId, "B1", "B2")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            var pages = 0
            anonymise(read(listId)) {
                if (pages++ == 0) { // a delete on another phone, after the read
                    withRulesOff {
                        on.session
                            .firestore()
                            .document("lists/$listId/items/$b1")
                            .delete()
                            .await()
                    }
                }
            }
            assertEquals(2, pages)
            assertEquals(mapOf(b2 to listOf(null, null)), stored(listId))
        }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
