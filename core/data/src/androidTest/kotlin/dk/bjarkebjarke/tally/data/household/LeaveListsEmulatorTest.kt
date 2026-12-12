package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-22 HH-05.2 HH-06.1 HH-06.6 HH-06.8

/**
 * M2-22 against the Auth and Firestore emulators (`ui` job) with the project's rules: the list parts of Leave and the
 * self-heal (PLAN 3.1 Leave, users/{uid} self-heal order, Delete household). The user's own lists shared with the
 * household are unshared, in pages, before the Leave batch, before P6 and the clear, and before the owner's clear after
 * the cleanup; a process that ends after the unshare is resumed; afterwards the others no longer read those lists. The
 * users and helpers of [HouseholdsEmulatorTest] are the fixture.
 */
@RunWith(AndroidJUnit4::class)
class LeaveListsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorTest.() -> Unit) = on.emulatorTest { on.block() }

    @Test
    fun leaveUnsharesTheLeaversListsInPagesBeforeItsBatchAndTheOthersNoLongerReadThem() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val anns = shared(1)
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobs = shared(UNSHARE_PAGE + 1) // more than one page
            val private = created("Private")
            signIn("Ann")
            assertTrue(bobs.all { readable(it) })

            signIn("Bob")
            assertEquals(Leaving.Left, households.leave(home))
            assertEquals(List(bobs.size + 1) { null }, (bobs + private).map { read("lists/$it")["sharedWith"] })
            assertNull(read("users/$bob")["householdId"])
            assertFalse(readable(anns.single())) // HH-05.1
            signIn("Ann")
            assertFalse(bobs.any { readable(it) })
            assertEquals(home, read("lists/${anns.single()}")["sharedWith"]) // only the leaver's lists
        }

    @Test
    fun aLeaveThatEndedAfterTheUnshareLeftAMemberWithPrivateListsAndALeaveAgainFinishes() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val anns = shared(1)
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobs = shared(2)
            assertFalse(start.unshareOwnLists(ann, home)) // only the signed-in user's own lists
            assertTrue(start.unshareOwnLists(bob, home)) // the process ends here, before the Leave batch
            assertEquals(listOf(null, null), bobs.map { read("lists/$it")["sharedWith"] })
            assertEquals(home, read("users/$bob")["householdId"]) // still a member
            signIn("Ann")
            assertFalse(bobs.any { readable(it) })
            assertEquals(home, read("lists/${anns.single()}")["sharedWith"])

            signIn("Bob")
            assertEquals(Leaving.Left, households.leave(home))
            assertNull(read("users/$bob")["householdId"])
        }

    @Test
    fun aRemovedMembersSelfHealUnsharesBeforeTheClearAndAStartThatEndedBetweenResumes() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobs = shared(2)
            signIn("Ann")
            removeMember(home, bob)
            assertTrue(bobs.all { readable(it) }) // until Bob's self-heal (M2-23 adds the owner's unshare)

            signIn("Bob")
            healEndingBeforeTheClear { it is HouseholdNotice.Removed }
            assertEquals(listOf(null, null), bobs.map { read("lists/$it")["sharedWith"] })
            assertEquals(home, read("users/$bob")["householdId"]) // kept for the next start
            signIn("Ann")
            assertFalse(bobs.any { readable(it) })

            signIn("Bob")
            heal { it is HouseholdNotice.Removed }
            assertNull(read("users/$bob")["householdId"])
        }

    @Test
    fun underAnotherOwnersTombstoneTheSelfHealUnsharesBeforeP6AndTheClearAndResumes() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobs = shared(2)
            signIn("Ann")
            softDelete(home)

            signIn("Bob")
            healEndingBeforeTheClear { it is HouseholdNotice.HouseholdDeleted }
            assertEquals(listOf(null, null), bobs.map { read("lists/$it")["sharedWith"] }) // HH-06.6: Bob's again
            assertFalse(read("households/$home/members/$bob").exists()) // P6 after the unshare
            assertEquals(home, read("users/$bob")["householdId"])
            heal { it is HouseholdNotice.HouseholdDeleted }
            assertNull(read("users/$bob")["householdId"])
        }

    @Test
    fun theOwnersDeleteHouseholdAndTheResumedCleanupUnshareTheOwnersListsBeforeTheClear() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val anns = shared(2)
            assertEquals(Deletion.Deleted, households.deleteHousehold(home))
            assertEquals(listOf(null, null), anns.map { read("lists/$it")["sharedWith"] })
            assertNull(read("users/$ann")["householdId"])

            val away = member(households.create("Away"))
            val again = shared(1)
            softDelete(away) // the process ends right after the soft delete
            assertNull(SelfHealNotices(HouseholdsEmulatorTest.EndsBeforeTheClear(start), names).pending().first())
            assertNull(read("lists/${again.single()}")["sharedWith"]) // after the cleanup, before the clear
            assertEquals(away, read("users/$ann")["householdId"])
            assertNull(SelfHealNotices(start, names).pending().first()) // the next start: the clear
            assertNull(read("users/$ann")["householdId"])
        }

    /** [count] new lists of the signed-in user, each shared with their household. */
    private suspend fun HouseholdsEmulatorTest.shared(count: Int): List<String> {
        val ids = List(count) { created("Shared $it") }
        ids.forEach { assertEquals(ListSharing.Done, lists.share(it)) }
        return ids
    }

    /** A new private list of the signed-in user, on the server. */
    private suspend fun HouseholdsEmulatorTest.created(name: String): String {
        val id = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id
        session.firestore().waitForPendingWrites().await()
        return id
    }

    /** Whether the rules let the signed-in user read the list [id] from the server. */
    private suspend fun HouseholdsEmulatorTest.readable(id: String) =
        try {
            session
                .firestore()
                .document("lists/$id")
                .get(Source.SERVER)
                .await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    /** A start whose notice [expected] allows, acknowledged, in a process that ends before the clear. */
    private suspend fun HouseholdsEmulatorTest.healEndingBeforeTheClear(expected: (HouseholdNotice?) -> Boolean) =
        SelfHealNotices(HouseholdsEmulatorTest.EndsBeforeTheClear(start), names).run {
            assertTrue(expected(pending().first()))
            acknowledge()
        }

    /** A start whose notice [expected] allows, acknowledged. */
    private suspend fun HouseholdsEmulatorTest.heal(expected: (HouseholdNotice?) -> Boolean) =
        SelfHealNotices(start, names).run {
            assertTrue(expected(pending().first()))
            acknowledge()
        }
}
