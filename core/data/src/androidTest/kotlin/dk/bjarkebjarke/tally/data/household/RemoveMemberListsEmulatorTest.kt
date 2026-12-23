package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.REMOVE_UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-23 HH-06.1
// trace: M2-147 HH-06.1

/**
 * M2-23 against the Auth and Firestore emulators (`ui` job) with the project's rules: the list part of Remove member
 * (PLAN 3.1 Remove member): the owner sets `sharedWith = null` on the removed member's lists shared with the household,
 * in pages of [REMOVE_UNSHARE_PAGE], before the marker's delete, after the Remove batch and in the owner-start marker
 * resume; an unshare denied because the person is a member again or the household was deleted deletes the marker
 * instead, and one denied for another reason (M2-147: a list changed after the query) is listed and sent again.
 */
@RunWith(AndroidJUnit4::class)
class RemoveMemberListsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    private var phone: SecondPhone? = null
    private val phone2 get() = phone ?: SecondPhone(on).also { phone = it }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        phone?.tearDown()
        on.tearDown()
    }

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    @Test
    fun theRemovalUnsharesTheRemovedMembersListsInPagesThenDeletesTheMarkerAndLeavesTheOthersListsShared() =
        fixture {
            val home = withBob(bobShares = REMOVE_UNSHARE_PAGE + 1) // more than one page
            signIn("Ann")
            assertTrue(home.bobs.all { readable(it) })

            assertEquals(Removal.Removed, households.removeMember(home.id, home.bob))
            assertFalse(read("households/${home.id}/removed/${home.bob}").exists())
            assertFalse(home.bobs.any { readable(it) }) // the owner no longer reads Bob's lists
            assertEquals(listOf(home.id), sharedWith(home.anns)) // the owner's own stay shared
            signIn("Bob")
            assertEquals(List(home.bobs.size) { null }, sharedWith(home.bobs))
        }

    @Test
    fun aMarkerLeftBeforeTheUnshareIsResumedAtTheOwnersNextStartUnsharingBeforeItsDelete() =
        fixture {
            val home = withBob(bobShares = 2)
            signIn("Ann")
            removeMember(home.id, home.bob) // the batch alone: the process ended before the unshare
            val db = session.firestore().apply { disableNetwork().await() } // the unshare's query fails UNAVAILABLE
            // R2-02: false at once; a marker delete sent first, or after any failure, would wait for the server
            assertEquals(false, withTimeoutOrNull(3_000) { finishRemoval(db, home.id, home.bob) })
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            assertTrue(read("households/${home.id}/removed/${home.bob}").exists())
            assertTrue(home.bobs.all { readable(it) }) // still shared

            assertNull(SelfHealNotices(start, names, appScope).pending().first()) // the first value comes first
            settled()
            assertFalse(read("households/${home.id}/removed/${home.bob}").exists())
            assertFalse(home.bobs.any { readable(it) }) // the owner no longer reads Bob's lists
        }

    @Test
    fun aDeniedUnshareBecauseTheMemberRejoinedDeletesTheMarkerAndLeavesTheListsShared() =
        fixture {
            val home = withBob(bobShares = 1)
            signIn("Ann")
            val again = checkNotNull(households.inviteCode(home.id))
            removeMember(home.id, home.bob) // the marker is left
            signIn("Bob") // the removal self-heal (it unshares Bob's lists), then a rejoin and a share again
            val notices = SelfHealNotices(start, names, appScope)
            assertTrue(notices.pending().first() is HouseholdNotice.Removed)
            notices.acknowledge()
            assertEquals(Membership.Member(home.id), households.join(again)) // a member again
            home.bobs.forEach { assertEquals(ListSharing.Done, lists.share(it)) } // the owner's query lists them
            signIn("Ann")

            assertNull(SelfHealNotices(start, names, appScope).pending().first())
            settled()
            assertFalse(read("households/${home.id}/removed/${home.bob}").exists()) // deleted, not retried
            assertTrue(home.bobs.all { readable(it) }) // still shared: Bob is a member
        }

    @Test
    fun aListItsCreatorUnsharesBetweenTheQueryAndItsPageLeavesNoOtherListShared() =
        fixture {
            val home = withBob(bobShares = REMOVE_UNSHARE_PAGE + 1) // the denied page and a later one
            phone2.signIn("Bob")
            val member2 = FirestoreCurrentMembership(phone2.session, phone2.auth)
            val lists2 = FirestoreLists(phone2.session, phone2.auth, member2)
            assertUnshared(home) { assertEquals(ListSharing.Done, lists2.stopSharing(it)) }
        }

    @Test
    fun aListDeletedBetweenTheQueryAndItsPageLeavesNoOtherListShared() =
        fixture {
            val home = withBob(bobShares = REMOVE_UNSHARE_PAGE + 1)
            assertUnshared(home) {
                val delete = JSONObject().put("delete", EmulatorRest.document("lists/$it"))
                EmulatorRest.commitAsAdmin(delete, idempotent = true)
            }
        }

    /** The owner's work on [home]'s left marker, with [change] to a list of its first page (query order: by id). */
    private suspend fun HouseholdsEmulatorFixture.assertUnshared(
        home: Home,
        change: suspend (String) -> Unit,
    ) {
        signIn("Ann")
        removeMember(home.id, home.bob)
        val first = home.bobs.min()
        val changed = duringTheUnshareOf(first) { change(first) }
        assertTrue(finishRemoval(session.firestore(), home.id, home.bob))
        changed.await()
        assertFalse(read("households/${home.id}/removed/${home.bob}").exists())
        assertFalse(home.bobs.any { readable(it) })
        assertEquals(listOf(home.id), sharedWith(home.anns))
    }

    @Test
    fun aHouseholdDeletedBetweenTheQueryAndItsPageDeletesTheMarkerAndLeavesTheListsToTheirCreator() =
        fixture {
            val home = withBob(bobShares = 1)
            signIn("Ann")
            removeMember(home.id, home.bob)
            val deleted = duringTheUnshareOf(home.bobs.single()) { tombstone(home.id) }
            assertTrue(finishRemoval(session.firestore(), home.id, home.bob))
            deleted.await()
            assertFalse(read("households/${home.id}/removed/${home.bob}").exists())
            signIn("Bob")
            assertEquals(listOf(home.id), sharedWith(home.bobs)) // only the creator unshares under a tombstone
        }

    @Test
    fun aPageDeniedOnEveryTryKeepsTheMarkerForTheOwnersNextStart() =
        fixture {
            val home = withBob(bobShares = 2)
            signIn("Ann")
            removeMember(home.id, home.bob)
            schemaVersion(home.bobs.first(), JSONObject().put("stringValue", "1")) // the rules deny its update
            assertFalse(finishRemoval(session.firestore(), home.id, home.bob))
            assertTrue(read("households/${home.id}/removed/${home.bob}").exists())

            schemaVersion(home.bobs.first(), JSONObject().put("integerValue", "1"))
            assertNull(SelfHealNotices(start, names, appScope).pending().first()) // the next start
            settled()
            assertFalse(read("households/${home.id}/removed/${home.bob}").exists())
            assertFalse(home.bobs.any { readable(it) })
        }

    /** The household [id] soft-deleted by another phone of its owner, past the rules (the fields the clients read). */
    private fun tombstone(id: String) {
        val fields = JSONObject().put("deleted", JSONObject().put("booleanValue", true))
        val household = JSONObject().put("name", EmulatorRest.document("households/$id")).put("fields", fields)
        val mask = JSONObject().put("fieldPaths", JSONArray(listOf("deleted")))
        EmulatorRest.commitAsAdmin(JSONObject().put("update", household).put("updateMask", mask), idempotent = true)
    }

    /** Ann's household [id] with one list of hers ([anns]) and [bobs] of Bob's shared with it; Bob signed in. */
    private class Home(
        val id: String,
        val ann: String,
        val bob: String,
        val anns: List<String>,
        val bobs: List<String>,
    )

    private suspend fun HouseholdsEmulatorFixture.withBob(bobShares: Int): Home {
        val ann = signIn("Ann")
        val id = member(households.create("Home"))
        val code = checkNotNull(households.inviteCode(id))
        val anns = shared(1)
        val bob = signIn("Bob")
        assertEquals(Membership.Member(id), households.join(code))
        return Home(id, ann, bob, anns, shared(bobShares))
    }

    /** [count] new lists of the signed-in user, each shared with their household. */
    private suspend fun HouseholdsEmulatorFixture.shared(count: Int): List<String> {
        val ids =
            List(count) {
                val id = (lists.create(ListKind.PLAIN, "Shared $it") as ListCreation.Created).id
                session.firestore().waitForPendingWrites().await()
                id
            }
        ids.forEach { assertEquals(ListSharing.Done, lists.share(it)) }
        return ids
    }

    /** Each list's `sharedWith`, read from the server by the signed-in user (its creator or an owner who reads it). */
    private suspend fun HouseholdsEmulatorFixture.sharedWith(ids: List<String>) =
        ids.map { read("lists/$it")["sharedWith"] }

    /** Whether the rules let the signed-in user read the list [id] from the server. */
    private suspend fun HouseholdsEmulatorFixture.readable(id: String) =
        runCatching {
            session
                .firestore()
                .document("lists/$id")
                .get(Source.SERVER)
                .await()
        }.isSuccess
}
