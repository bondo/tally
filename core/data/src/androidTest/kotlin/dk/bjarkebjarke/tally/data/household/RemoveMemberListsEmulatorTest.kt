package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.REMOVE_UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-23 HH-06.1

/**
 * M2-23 against the Auth and Firestore emulators (`ui` job) with the project's rules: the list part of Remove member
 * (PLAN 3.1 Remove member): the owner sets `sharedWith = null` on the removed member's lists shared with the household,
 * in pages of [REMOVE_UNSHARE_PAGE], before the marker's delete, after the Remove batch and in the owner-start marker
 * resume; a denied unshare (the person is a member again) deletes the marker instead.
 */
@RunWith(AndroidJUnit4::class)
class RemoveMemberListsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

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
