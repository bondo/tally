package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.account.FirebaseAccountDeletion
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.INVITE_PAGE
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.LEAVE_BATCH_INVITES
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.REMOVE_BATCH_INVITES
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Revoking
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.household.Transfer
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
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

// trace: M2-372.1.2
// trace: M2-372.1.2.1
// trace: M2-372.3.1
// trace: M2-372.1.1 SYNC-01.7

/**
 * M2-372.1.2 (RA-03) on the emulators: the phone has too little space left, by
 * [dk.bjarkebjarke.tally.data.TestSessions.freeSpace]. A change of the household is refused before the server is asked,
 * and what goes in pages stops before the next one. The self-heal waits for a start with room.
 */
@RunWith(AndroidJUnit4::class)
class FullPhoneHouseholdEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    /** Room for the next [looks] looks at the free space, and then too little by one byte; with none given, for all. */
    private fun room(looks: Int = Int.MAX_VALUE) {
        var left = looks
        on.sessions.freeSpace = { if (left-- > 0) FreeSpace.LEAST else FreeSpace.LEAST - 1 }
    }

    /** [change] is [answer] with no connection either: the server was not asked, and nothing waits to be sent. */
    private suspend fun <R> HouseholdsEmulatorFixture.refused(
        answer: R,
        change: suspend () -> R,
    ) {
        val db = session.firestore()
        room(looks = 0)
        db.disableNetwork().await()
        assertEquals(answer, withTimeoutOrNull(ANSWER_MS) { change() })
        assertTrue(session.queuedSent()) // offline: nothing is queued
        db.enableNetwork().await()
        room()
    }

    /** Ann's household with Bob in it, who made [bobsInvites]; Ann is signed in. */
    private suspend fun HouseholdsEmulatorFixture.withBob(bobsInvites: Int = 0): Pair<String, String> {
        signIn("Ann")
        val home = member(households.create("Home"))
        val code = checkNotNull(households.inviteCode(home))
        val bob = signIn("Bob")
        assertEquals(Membership.Member(home), households.join(code))
        repeat(bobsInvites) { checkNotNull(households.inviteCode(home)) }
        signIn("Ann")
        return home to bob
    }

    /** The path of a list the signed-in user made and shared with their household. */
    private suspend fun HouseholdsEmulatorFixture.sharedList(): String {
        val lists = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth))
        val id = (lists.create(ListKind.PLAIN, "Shared") as ListCreation.Created).id
        session.firestore().waitForPendingWrites().await()
        assertEquals(ListSharing.Done, lists.share(id))
        return "lists/$id"
    }

    @Test
    fun aCreateARenameAndAJoinAreRefusedAndMadeOnceThereIsRoom() =
        fixture {
            val profiles = FirestoreProfileRepository(session, auth)
            val ann = signIn("Ann")
            refused(Membership.NoRoom) { households.create("Home") }
            assertEquals(listOf(null, "Ann"), fields("users/$ann", "householdId", "name"))
            val home = member(households.create("Home"))
            refused(Renaming.NoRoom) { profiles.rename("Annie") }
            assertEquals(listOf(home, "Ann"), fields("users/$ann", "householdId", "name"))
            assertEquals(Renaming.Renamed, profiles.rename("Annie"))
            assertEquals(mapOf(ann to listOf("owner", "Annie")), members(home))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            refused(Membership.NoRoom) { households.join(code) }
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
            assertEquals(Membership.Member(home), households.join(code)) // the invite was not used up
        }

    /** The first save of the name, which needs no connection: with room it is queued, and the answer is not awaited. */
    @Test
    fun aNameIsRefusedBeforeItIsQueuedAndSavedOnceThereIsRoom() =
        fixture {
            val profiles = FirestoreProfileRepository(session, auth)
            val ann = signIn("Ann", nameSaved = false)
            val me = "users/$ann"
            read(me) // the phone knows the doc, as at the name step
            refused(NameSaving.NoRoom) { profiles.saveName("Ann") }
            check(session.clear()) // a doc the phone does not know: the account is asked about first
            room(looks = 1) // filled up meanwhile
            assertEquals(NameSaving.NoRoom, profiles.saveName("Ann"))
            assertTrue(session.queuedSent())
            assertEquals(listOf(null), fields(me, "name"))
            room()
            assertEquals(NameSaving.Queued, profiles.saveName("Ann"))
            assertTrue(session.queuedSent())
            assertEquals(listOf("Ann"), fields(me, "name"))
            auth.signOut()
            room(looks = 0)
            assertEquals(NameSaving.Failed, profiles.saveName("Ann")) // nobody to say it to
        }

    /** A sign-up with an email that has an account (AUTH-05.8): the name step asks for the name later. */
    @Test
    fun aNameForAnAccountWithNoneIsNotAskedAboutAndSavedOnceThereIsRoom() =
        fixture {
            val profiles = FirestoreProfileRepository(session, auth)
            val ann = signIn("Ann", nameSaved = false)
            check(session.clear()) // the phone knows nothing, as right after a sign-in
            room(looks = 0)
            profiles.saveNameIfNone("Ann")
            assertTrue(session.queuedSent())
            val copy =
                runCatching {
                    session
                        .firestore()
                        .document("users/$ann")
                        .get(Source.CACHE)
                        .await()
                }
            assertTrue(copy.isFailure) // what the server answers would be in the phone's copy
            room()
            assertEquals(listOf(null), fields("users/$ann", "name"))
            check(session.clear())
            profiles.saveNameIfNone("Ann")
            assertTrue(session.queuedSent())
            assertEquals(listOf("Ann"), fields("users/$ann", "name"))
        }

    /** R1-01 of #1914: one with more invites than the batch takes did not leave, but their lists were unshared. */
    @Test
    fun aLeaveIsRefusedBeforeItsUnshareAndMadeOnceThereIsRoom() =
        fixture {
            val (home) = withBob()
            val bob = signIn("Bob")
            val invites = LEAVE_BATCH_INVITES + 1 // one page and a full batch
            repeat(invites) { checkNotNull(households.inviteCode(home)) }
            val list = sharedList()
            room(looks = 0)
            assertEquals(Leaving.NoRoom, households.leave(home)) // online: what it would send, it could
            assertEquals(home, read(list)["sharedWith"])
            refused(Leaving.NoRoom) { households.leave(home) }
            assertEquals(invites, codes(details.openInvites(home)).size)
            room(looks = 1) // the Leave's, not its page's
            assertEquals(Leaving.NoRoom, households.leave(home))
            room()
            assertEquals(invites, codes(details.openInvites(home)).size)
            assertTrue(bob in members(home))
            assertNull(read(list)["sharedWith"]) // as in any Leave that is interrupted
            assertEquals(Leaving.Left, households.leave(home))
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
        }

    @Test
    fun anInviteAndItsRevokeAreRefusedAndMadeOnceThereIsRoom() =
        fixture {
            val (home) = withBob()
            refused(InviteResult.NoRoom) { households.createInvite(home) }
            assertEquals(emptySet<String>(), invitesOf(home))
            val code = checkNotNull(households.inviteCode(home))
            refused(Revoking.NoRoom) { details.revokeInvite(code) }
            assertEquals(setOf(code), invitesOf(home))
            assertEquals(Revoking.Revoked, details.revokeInvite(code))
        }

    /** R1-01 of #1989: the household screen reads them at each return to it, and Firestore stores what it reads. */
    @Test
    fun theOpenInvitesAreNotReadUntilThereIsRoomAndAnExpiredOneStaysTillThen() =
        fixture {
            val (home) = withBob()
            now -= 2 * Invites.LIFETIME_MS
            val expired = checkNotNull(households.inviteCode(home))
            now += 2 * Invites.LIFETIME_MS
            val open = checkNotNull(households.inviteCode(home))
            for (reads in 0..1) { // not the household, then not the invites
                room(reads)
                assertNull("$reads", details.openInvites(home))
            }
            room(looks = 2) // both reads', not the delete's
            assertEquals(setOf(open), codes(details.openInvites(home)))
            assertEquals(setOf(open, expired), invitesOf(home))
            room()
            assertEquals(setOf(open), codes(details.openInvites(home)))
            assertEquals(setOf(open), invitesOf(home))
        }

    @Test
    fun aRemovalATransferAndADeleteAreRefusedAndTheTransferIsMadeOnceThereIsRoom() =
        fixture {
            val (home, bob) = withBob()
            val before = members(home)
            refused(Removal.NoRoom) { households.removeMember(home, bob) }
            refused(Transfer.NoRoom) { households.transferOwnership(home, bob) }
            refused(Deletion.NoRoom) { households.deleteHousehold(home) }
            assertEquals(before, members(home))
            assertEquals(listOf(false, "Home"), fields("households/$home", "deleted", "name"))
            assertEquals(Transfer.Transferred, households.transferOwnership(home, bob))
        }

    @Test
    fun aRemovalStopsBeforeTheNextPageAndTheMemberStays() =
        fixture {
            val invites = INVITE_PAGE + 1 + REMOVE_BATCH_INVITES // two pages and a full batch
            val (home, bob) = withBob(invites)
            room(looks = 2) // the removal's and the first page's
            assertEquals(Removal.NoRoom, households.removeMember(home, bob))
            assertEquals(invites - INVITE_PAGE, invitesOf(home).size)
            room(looks = 2) // the removal's and the last page's, not the batch's
            assertEquals(Removal.NoRoom, households.removeMember(home, bob))
            assertEquals(REMOVE_BATCH_INVITES, invitesOf(home).size)
            assertTrue(bob in members(home))
            room()
            assertEquals(Removal.Removed, households.removeMember(home, bob))
            assertFalse(bob in members(home))
        }

    @Test
    fun whatFollowsARemovalStopsBeforeEachWriteAndGoesOnAtAStartWithRoom() =
        fixture {
            val (home, bob) = withBob()
            signIn("Bob")
            val list = sharedList()
            val ann = signIn("Ann")
            val marker = "households/$home/removed/$bob"
            room(looks = 2) // the removal's and its batch's, not the unshare's
            assertEquals(Removal.Removed, households.removeMember(home, bob))
            assertEquals(home, read(list)["sharedWith"])
            room(looks = 1) // the markers' read, not the unshare
            assertFalse(start.deleteRemovedMarkers(ann, home))
            assertEquals(home, read(list)["sharedWith"])
            room(looks = 2) // the unshare's, not the marker's
            assertFalse(start.deleteRemovedMarkers(ann, home))
            assertTrue(runCatching { read(list) }.isFailure) // no longer shared with Ann
            assertTrue(read(marker).exists())
            room()
            assertTrue(start.deleteRemovedMarkers(ann, home))
            assertFalse(read(marker).exists())
        }

    @Test
    fun aDeletedHouseholdIsCleanedUpAtAStartWithRoom() =
        fixture {
            val (home) = withBob()
            val ann = checkNotNull(start.signedInUid())
            checkNotNull(households.inviteCode(home))
            room(looks = 1) // the deletion's, not its first page's
            assertEquals(Deletion.Deleted, households.deleteHousehold(home))
            assertEquals(1, invitesOf(home).size)
            assertFalse(start.cleanUpDeleted(ann, home))
            assertEquals(1, invitesOf(home).size)
            room()
            assertTrue(start.cleanUpDeleted(ann, home))
            room(looks = 0)
            assertFalse(start.unshareOwnLists(ann, home))
            assertFalse(start.clear(ann)) // the rules would take it now
            room()
            assertNull(SelfHealNotices(start, names, appScope).startCheck())
            assertEquals(HouseholdFacts.NoHousehold, start.read(ann))
            assertEquals(emptySet<String>(), invitesOf(home))
        }

    /** M2-372.3.1: Firestore stores what it reads, so the self-heal looks before each read, as Delete account does. */
    @Test
    fun theSelfHealAndDeleteAccountReadNothingUntilThereIsRoom() =
        fixture {
            val deletion = FirebaseAccountDeletion(auth, session)
            val (home) = withBob()
            val ann = checkNotNull(start.signedInUid())
            room(looks = 0)
            assertNull(start.read(ann))
            assertNull(deletion.hasOtherMembers(ann, home))
            val own = session.firestore().document("users/$ann")
            assertTrue(runCatching { own.get(Source.CACHE).await() }.isFailure) // the sign-in emptied the copy
            for (reads in 1..2) { // the user's doc, then the own member doc too
                room(reads)
                assertNull("$reads", start.read(ann))
            }
            room(looks = 3) // and the household
            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Live(ann)), start.read(ann))
            assertNull(deletion.hasOtherMembers(ann, home)) // Delete account's next read
            room()
            assertEquals(true, deletion.hasOtherMembers(ann, home))
        }

    /** As a removal looks, the household is read past the rules' refusal, and then the user's doc once more. */
    @Test
    fun aRemovalIsNotReadToItsEndUntilThereIsRoom() =
        fixture {
            val (home, bob) = withBob()
            removeMember(home, bob)
            signIn("Bob")
            for (reads in 2..3) { // not the household, then not the last one
                room(reads)
                assertNull("$reads", start.read(bob))
            }
            room()
            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Refused), start.read(bob))
        }

    private companion object {
        const val ANSWER_MS = 3_000L // a write that is queued, or a transaction, does not end by then
    }
}
