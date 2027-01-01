package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.account.FirestoreAccountLists
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.acknowledge
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

// trace: M4-05

/**
 * M4-05 (M4.md K12) against the Auth and Firestore emulators (`ui` job) with the project's rules: what this app does
 * with a list of a type it does not know, [MADE_UP], as a newer app would have made it (seeded past the rules). It is
 * never shown, and whatever goes by the documents and not by the type still works on it. Ann owns the household Home,
 * which Bob is in.
 */
@RunWith(AndroidJUnit4::class)
class UnknownKindEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val membership by lazy { FirestoreCurrentMembership(on.session, on.auth) }
    private val lists by lazy { FirestoreLists(on.session, on.auth, membership) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private val uid = mutableMapOf<String, String>()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's household Home with Bob in it: its id; Bob is signed in at the end. */
    private suspend fun home(): String {
        uid["Ann"] = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        uid["Bob"] = on.signIn("Bob")
        assertEquals(Membership.Member(home), on.households.join(code))
        return home
    }

    /** A list [by] made, seeded past the rules with one item by each of [itemsBy] ("Ann 0", "Bob 1"): its id. */
    private fun seed(
        by: String,
        sharedWith: String?,
        kind: String = MADE_UP,
        itemsBy: List<String> = listOf(by, by),
        deleting: Boolean = false,
    ): String {
        val list =
            on.session
                .firestore()
                .collection("lists")
                .document()
        val fields =
            mapOf(
                "kind" to kind,
                "name" to "$by's",
                "createdBy" to uid.getValue(by),
                "sharedWith" to sharedWith,
                "schemaVersion" to 1,
                "createdAt" to AT,
                "updatedAt" to AT,
                "itemCount" to itemsBy.size,
                "haveCount" to 0,
            )
        EmulatorRest.seedFields("lists/${list.id}", if (deleting) fields + ("deleting" to true) else fields)
        itemsBy.forEachIndexed { i, name ->
            val author = uid.getValue(name)
            val item = mapOf("name" to "$name $i", "have" to false, "createdBy" to author, "updatedBy" to author)
            val at = mapOf("createdAt" to AT, "updatedAt" to AT)
            EmulatorRest.seedFields("lists/${list.id}/items/${list.collection("items").document().id}", item + at)
        }
        return list.id
    }

    /** Makes [listId] a list of a type the app knows, past the rules; nothing else of it changes. */
    private fun makeKnown(listId: String) {
        val kind = JSONObject().put("kind", JSONObject().put("stringValue", ListKind.PLAIN.name))
        val list = JSONObject().put("name", EmulatorRest.document("lists/$listId")).put("fields", kind)
        val mask = JSONObject().put("fieldPaths", JSONArray(listOf("kind")))
        EmulatorRest.commitAsAdmin(JSONObject().put("update", list).put("updateMask", mask), idempotent = true)
    }

    /** The overview's lists, once the server answered it and it holds [known], which its queries return too. */
    private suspend fun overview(vararg known: String): Set<String> {
        val read =
            withTimeout(WAIT_MS) {
                lists
                    .overview()
                    .first { read -> read?.answered == true && read.lists.map { it.id }.containsAll(known.toList()) }
            }
        return checkNotNull(read).lists.map { it.id }.toSet()
    }

    private suspend fun exported(): Set<String> =
        (FirestoreExportSource(on.session, membership).read() as ExportRead.Lists).lists.map { it.list.id }.toSet()

    /** What the screen of [listId] first shows once it no longer loads. */
    private suspend fun opened(listId: String): OpenList =
        withTimeout(WAIT_MS) { items.open(listId).first { it != OpenList.Loading } }

    /** When the server last wrote [listId] and each of its items, by path; a write queued here reaches it first. */
    private suspend fun written(listId: String): Map<String, String> {
        check(on.session.awaitPendingWrites())
        return (EmulatorAdminReads.documents("lists/$listId/items") + EmulatorAdminReads.read("lists/$listId", false))
            .associate { it.getString("name") to it.getString("updateTime") }
    }

    /** [listId]'s type, household and number of items on the server; no type when the list is gone. */
    private fun stored(listId: String): Triple<String?, String?, Int> {
        val (kind, home) = listOf("kind", "sharedWith").map { EmulatorAdminReads.stringField("lists/$listId", it) }
        return Triple(kind, home, EmulatorAdminReads.ids("lists/$listId/items").size)
    }

    /** Each item's `createdBy` and `updatedBy` on the server, by its name. */
    private fun authors(listId: String): Map<String, List<String?>> =
        EmulatorAdminReads.documents("lists/$listId/items").associate { item ->
            val fields = item.getJSONObject("fields")
            val (name, by, last) =
                listOf("name", "createdBy", "updatedBy").map { fields.getJSONObject(it).opt("stringValue") as String? }
            checkNotNull(name) to listOf(by, last)
        }

    private fun both(name: String) = List(2) { uid.getValue(name) }

    @Test
    fun theOverviewTheOpenListAndTheExportLeaveItOutAndWriteNothingUntilItsTypeIsKnown() =
        on.emulatorTest {
            val home = home()
            val known = seed("Ann", home, ListKind.PLAIN.name)
            val shared = seed("Ann", home)
            val private = seed("Ann", null)
            val before = written(shared) + written(private)
            for ((name, unknown) in listOf("Ann" to listOf(shared, private), "Bob" to listOf(shared))) {
                on.signIn(name)
                assertEquals(setOf(known), overview(known))
                assertEquals(setOf(known), exported())
                unknown.forEach { assertEquals(name, OpenList.AccessLost, opened(it)) }
                assertEquals(name, before, written(shared) + written(private)) // here: a sign-in drops unsent writes
            }

            // Only the type hid them: the same lists show, with their items, once they are of one the app knows.
            makeKnown(shared)
            makeKnown(private)
            on.signIn("Ann")
            assertEquals(setOf(known, shared, private), overview(known, shared, private))
            assertEquals(2, (opened(private) as OpenList.Open).items.size)
            on.signIn("Bob")
            assertEquals(setOf(known, shared), overview(known, shared))
            assertEquals(setOf(known, shared), exported())
            assertEquals(2, (opened(shared) as OpenList.Open).items.size)
        }

    @Test
    fun aLeaveUnsharesTheLeaversAndNoOther() =
        on.emulatorTest {
            val home = home()
            val (anns, bobs) = seed("Ann", home) to seed("Bob", home)
            assertEquals(Leaving.Left, on.households.leave(home))
            assertEquals(Triple(MADE_UP, null, 2), stored(bobs))
            assertEquals(Triple(MADE_UP, home, 2), stored(anns))
        }

    @Test
    fun aRemovalUnsharesTheRemovedMembersAndNoOther() =
        on.emulatorTest {
            val home = home()
            val (anns, bobs) = seed("Ann", home) to seed("Bob", home)
            on.signIn("Ann")
            assertEquals(Removal.Removed, on.households.removeMember(home, uid.getValue("Bob")))
            assertEquals(Triple(MADE_UP, null, 2), stored(bobs))
            assertEquals(Triple(MADE_UP, home, 2), stored(anns))
        }

    @Test
    fun aDeletedHouseholdUnsharesTheOwnersAtOnceAndAMembersAtTheirNextStart() =
        on.emulatorTest {
            val home = home()
            val (anns, bobs) = seed("Ann", home) to seed("Bob", home)
            on.signIn("Ann")
            assertEquals(Deletion.Deleted, on.households.deleteHousehold(home))
            assertEquals(Triple(MADE_UP, null, 2), stored(anns))
            assertEquals(Triple(MADE_UP, home, 2), stored(bobs)) // only its creator may, under a tombstone
            on.signIn("Bob")
            val notices = SelfHealNotices(on.start, on.names, on.appScope)
            assertTrue(notices.startCheck() is HouseholdNotice.HouseholdDeleted)
            notices.acknowledge()
            assertEquals(Triple(MADE_UP, null, 2), stored(bobs))
        }

    /** K12, accepted: it needs an app that knows the type, and no screen of this one offers it. */
    @Test
    fun aStopSharingIsFailedAndWritesNothing() =
        on.emulatorTest {
            val home = home()
            val bobs = seed("Bob", home)
            val before = written(bobs)
            assertEquals(ListSharing.Failed, lists.stopSharing(bobs))
            assertEquals(before, written(bobs))
            makeKnown(bobs) // only the type stopped it
            assertEquals(ListSharing.Done, lists.stopSharing(bobs))
        }

    @Test
    fun aFlaggedDeleteOfAnOwnAndOfAnothersSharedOneIsResumedAndFinishedAndAnUnflaggedOneStays() =
        on.emulatorTest {
            val home = home()
            val own = seed("Bob", null, itemsBy = List(ListDeletePass.PAGE + 1) { "Bob" }, deleting = true)
            val anns = seed("Ann", home, deleting = true)
            val kept = seed("Bob", home)
            val finished = FinishedDeletes(listOf(own, anns).associateWith { ListDeletion.Deleted }, answered = true)
            assertEquals(finished, withTimeout(WAIT_MS) { lists.finishDeletes() })
            assertEquals(List(2) { Triple(null, null, 0) }, listOf(own, anns).map(::stored))
            assertEquals(Triple(MADE_UP, home, 2), stored(kept))
        }

    @Test
    fun anAccountDeletionTakesTheOwnIdsOffAnothersAndDeletesTheOwnOnes() =
        on.emulatorTest {
            val home = home()
            val anns = seed("Ann", home, itemsBy = listOf("Ann", "Bob"))
            val own = listOf(seed("Bob", home, itemsBy = listOf("Bob", "Ann")), seed("Bob", null))
            val account = FirestoreAccountLists(on.session, on.auth, { _, _ -> }, {})
            assertTrue(withTimeout(WAIT_MS) { account.anonymiseOwnItems(uid.getValue("Bob"), home) })
            assertEquals(mapOf("Ann 0" to both("Ann"), "Bob 1" to listOf(null, null)), authors(anns))
            assertEquals(OwnLists.Gone, withTimeout(WAIT_MS) { account.deleteOwnLists(uid.getValue("Bob")) })
            assertEquals(List(2) { Triple(null, null, 0) }, own.map(::stored))
            assertEquals(Triple(MADE_UP, home, 2), stored(anns))
        }

    /** K12, accepted: a former member's ids stay on the items until an app that knows the type opens the list. */
    @Test
    fun aFormerMembersIdsStayOnItsItemsUntilItIsOpenedAsATypeTheAppKnows() =
        on.emulatorTest {
            val home = home()
            val anns = seed("Ann", home, itemsBy = listOf("Ann", "Bob"))
            assertEquals(Leaving.Left, on.households.leave(home))
            on.signIn("Ann")
            val before = written(anns)
            assertEquals(OpenList.AccessLost, opened(anns)) // the open list has ended, and nothing runs beside it
            assertEquals(before, written(anns))
            assertEquals(mapOf("Ann 0" to both("Ann"), "Bob 1" to both("Bob")), authors(anns))

            makeKnown(anns)
            on.signIn("Ann") // the phone's copy still holds the old type, and an open list shows the copy first
            val gone = mapOf("Ann 0" to both("Ann"), "Bob 1" to listOf(null, null))
            coroutineScope {
                val screen = launch { items.open(anns).collect {} }
                withTimeout(WAIT_MS) { while (authors(anns) != gone) delay(POLL_MS) }
                screen.cancel()
            }
        }

    private companion object {
        /** No type of any build, now or planned. */
        const val MADE_UP = "MADE_UP"
        const val WAIT_MS = 20_000L
        const val POLL_MS = 100L
        val AT = Date(1_700_000_000_000L)
    }
}
