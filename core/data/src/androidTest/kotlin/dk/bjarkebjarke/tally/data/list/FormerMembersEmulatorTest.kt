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
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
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

// trace: M2-25 HH-05.3

/**
 * M2-25 against the Auth and Firestore emulators (`ui` job) with the project's rules: an open list nulls the uids of
 * former members on its items (M2.md L6, Q1 A; PLAN 3.1 Items, 3.2) after a removal, a leave and a stop sharing, and
 * keeps a current member's and the creator's; the members come from the server, never the phone's copy; a page the
 * rules deny because an item changed in between is read again and sent once more. Ann owns the household Home, which
 * Bob, Cat and Dan join, and her list is shared with it; the users are [HouseholdsEmulatorTest]'s.
 */
@RunWith(AndroidJUnit4::class)
class FormerMembersEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private class Home(
        val id: String,
        val listId: String,
        val uids: Map<String, String>,
    )

    /** Ann's household with Bob, Cat and Dan as members, and Ann's list shared with it; Dan is signed in. */
    private suspend fun home(): Home {
        val ann = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val codes = List(3) { checkNotNull(on.households.inviteCode(home)) }
        val listId = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        synced()
        setShared(listId, home)
        val uids = mutableMapOf("Ann" to ann)
        for ((name, code) in listOf("Bob", "Cat", "Dan").zip(codes)) {
            uids[name] = on.signIn(name)
            assertEquals(Membership.Member(home), on.households.join(code))
        }
        return Home(home, listId, uids)
    }

    /** The list's share (or stop sharing, [householdId] null), as Share list writes it; seeded with the rules off. */
    private suspend fun setShared(
        listId: String,
        householdId: String?,
    ) {
        FirebaseEmulator.loadAllowAllRules()
        try {
            on.session
                .firestore()
                .document("lists/$listId")
                .update("sharedWith", householdId)
                .await()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** [block] with [listId] open as the signed-in user, as the screen holds it, [shown] what it shows. */
    private suspend fun <T> opened(
        listId: String,
        block: suspend CoroutineScope.(shown: MutableStateFlow<OpenList>) -> T,
    ): T =
        coroutineScope {
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val collector = launch { items.open(listId).collect { shown.value = it } }
            try {
                withTimeout(WAIT_MS) { shown.first { it is OpenList.Open } }
                block(shown)
            } finally {
                collector.cancel()
            }
        }

    /** Adds [names] to [listId] as the signed-in user; their ids, once sent. */
    private suspend fun add(
        listId: String,
        vararg names: String,
    ): List<String> =
        opened(listId) { _ ->
            names.map { name -> (items.add(listId, ItemFields(name)) as ItemAdd.Added).id }.also { synced() }
        }

    /** Ticks the item [id] of [listId] as the signed-in user, so its `updatedBy` is theirs. */
    private suspend fun tick(
        listId: String,
        id: String,
    ) = opened(listId) { shown ->
        val item = withTimeout(WAIT_MS) { shown.first { it.item(id) != null } }.item(id)
        assertEquals(ItemSave.Saved, items.save(listId, checkNotNull(item), ItemFields(item.name), true))
        synced()
    }

    private fun OpenList.item(id: String): ListItem? = (this as? OpenList.Open)?.items?.find { it.id == id }

    /** Each item's `createdBy` and `updatedBy` on the server, by id. */
    private suspend fun uids(listId: String): Map<String, List<String?>> =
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

    /** Opens [listId] as the signed-in user till it shows [expected] (by id) and the server holds it too. */
    private suspend fun openUntil(
        listId: String,
        expected: Map<String, List<String?>>,
    ) = opened(listId) { shown ->
        withTimeout(WAIT_MS) {
            shown.first { state ->
                (state as? OpenList.Open)?.items?.associate { it.id to listOf(it.createdBy, it.updatedBy) } == expected
            }
        }
        synced()
        assertEquals(expected, uids(listId))
    }

    @Test
    fun anOpenListNullsTheUidsOfARemovedMemberAndALeaverAndKeepsTheCurrentOnes() =
        on.emulatorTest {
            val home = home()
            val (ann, bob, dan) = listOf("Ann", "Bob", "Dan").map { checkNotNull(home.uids[it]) }
            on.signIn("Ann")
            val (a1) = add(home.listId, "A1")
            on.signIn("Bob")
            val bobs = add(home.listId, "B1", "B2", "B3", "B4") // with C1 and D1: more than a page of 3
            on.signIn("Dan")
            val (d1) = add(home.listId, "D1")
            tick(home.listId, bobs[0])
            on.signIn("Cat")
            val (c1) = add(home.listId, "C1")
            tick(home.listId, d1)
            on.signIn("Ann")
            val before = on.read("lists/${home.listId}/items/${bobs[0]}").getTimestamp("updatedAt")
            on.removeMember(home.id, bob)
            on.signIn("Cat")
            assertEquals(Leaving.Left, on.households.leave(home.id))

            on.signIn("Dan") // any member who opens the list
            openUntil(
                home.listId,
                mapOf(
                    a1 to listOf(ann, ann), // the creator's
                    bobs[0] to listOf(null, dan), // a removed member's, ticked by a current one
                    c1 to listOf(null, null), // a leaver's
                    d1 to listOf(dan, null), // a current member's, ticked by the leaver
                ) + bobs.drop(1).associateWith { listOf(null, null) },
            )
            // updatedAt stays, so the anonymise never wins over an edit (PLAN 3.2)
            assertEquals(before, on.read("lists/${home.listId}/items/${bobs[0]}").getTimestamp("updatedAt"))
        }

    @Test
    fun afterAStopSharingTheCreatorsOpenNullsEveryUidButTheirOwn() =
        on.emulatorTest {
            val home = home()
            val (ann, bob) = listOf("Ann", "Bob").map { checkNotNull(home.uids[it]) }
            on.signIn("Bob")
            val (b1) = add(home.listId, "B1")
            on.signIn("Ann")
            val (a1) = add(home.listId, "A1")
            tick(home.listId, b1)
            assertEquals(mapOf(a1 to listOf(ann, ann), b1 to listOf(bob, ann)), uids(home.listId))
            setShared(home.listId, null)
            openUntil(home.listId, mapOf(a1 to listOf(ann, ann), b1 to listOf(null, ann))) // Bob is still in Home
        }

    @Test
    fun theMembersComeFromTheServerSoOfflineNothingIsNulled() =
        on.emulatorTest {
            val home = home()
            val bob = checkNotNull(home.uids["Bob"])
            on.signIn("Bob")
            val (b1) = add(home.listId, "B1")
            on.signIn("Ann")
            on.removeMember(home.id, bob)
            val read = serverRead(home.listId)
            on.members(home.id) // the copy holds the members without Bob
            val db = on.session.firestore()
            db.disableNetwork().await()
            withTimeout(WAIT_MS) { FirestoreFormerMembers(on.session, on.auth).anonymise(read.first, read.second) }
            db.enableNetwork().await()
            synced()
            assertEquals(mapOf(b1 to listOf(bob, bob)), uids(home.listId))
        }

    @Test
    fun aPageDeniedBecauseAnItemChangedInBetweenIsReadAgainAndSentOnce() =
        on.emulatorTest {
            val home = home()
            val (bob, dan) = listOf("Bob", "Dan").map { checkNotNull(home.uids[it]) }
            on.signIn("Bob")
            val (b1) = add(home.listId, "B1")
            on.signIn("Ann")
            on.removeMember(home.id, bob)
            val read = serverRead(home.listId)
            var pages = 0
            val formerMembers =
                FirestoreFormerMembers(on.session, on.auth) {
                    if (pages++ == 0) renamedByDan(home.listId, b1, dan) // after the read, before the first page
                }
            withTimeout(WAIT_MS) { formerMembers.anonymise(read.first, read.second) }
            assertEquals(2, pages) // the denied page and the one after the second read
            assertEquals(mapOf(b1 to listOf(null, dan)), uids(home.listId))
            assertEquals("Dune", on.read("lists/${home.listId}/items/$b1").getString("name")) // Dan's edit stays
        }

    /** Dan's rename of [id] as another phone sends it (seeded with the rules off): `updatedBy` is now Dan's. */
    private suspend fun renamedByDan(
        listId: String,
        id: String,
        dan: String,
    ) {
        FirebaseEmulator.loadAllowAllRules()
        try {
            on.session
                .firestore()
                .document("lists/$listId/items/$id")
                .update("name", "Dune", "updatedBy", dan)
                .await()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** [listId]'s list and items from the server, as the open list's first server snapshot holds them. */
    private suspend fun serverRead(listId: String) =
        checkNotNull(ListDocs.toList(on.read("lists/$listId"))) to
            on.session
                .firestore()
                .collection("lists/$listId/items")
                .get(Source.SERVER)
                .await()
                .documents
                .mapNotNull(::item)

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
