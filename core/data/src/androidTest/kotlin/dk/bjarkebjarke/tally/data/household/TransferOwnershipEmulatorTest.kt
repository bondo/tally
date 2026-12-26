package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.Transfer
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-31.4 M2-347 HH-06.3

/**
 * M1-31.4 against the Auth and Firestore emulators (`ui` job) with the project's rules: Transfer ownership (PLAN 3.1)
 * over [FirestoreHouseholds], with the users and helpers of [HouseholdsEmulatorFixture]. A refused transfer
 * stops in the client before any write; the rules' own denials are tested in `firebase/test` (M1-53, transfer.test.ts).
 */
@RunWith(AndroidJUnit4::class)
class TransferOwnershipEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    // trace: M2-76
    @Test
    fun afterATransferTheHouseholdReadsWithTheNewOwnerAndBothRolesAndOnlyTheFormerOwnerMayLeave() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))

            signIn("Ann")
            assertEquals(Transfer.Transferred, households.transferOwnership(home, bob))
            assertEquals(bob, read("households/$home")["ownerUid"])
            val roles =
                mapOf(ann to listOf("member", "Ann"), bob to listOf("owner", "Bob"), cat to listOf("member", "Cat"))
            assertEquals(roles, members(home))
            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Live(bob)), start.read(ann))

            signIn("Bob")
            assertEquals(Leaving.Owner, households.leave(home)) // the new owner may not leave
            assertEquals(roles, members(home))
            signIn("Ann")
            assertEquals(Leaving.Left, households.leave(home)) // the former owner, a plain member now, may
            signIn("Bob")
            assertEquals(mapOf(bob to listOf("owner", "Bob"), cat to listOf("member", "Cat")), members(home))
        }

    // trace: M2-347
    @Test
    fun aTransferEmptiesCreatedByAndTheNewOwnerMayHandTheHouseholdBack() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))

            signIn("Ann")
            assertEquals(ann, read("households/$home")["createdBy"])
            assertEquals(Transfer.Transferred, households.transferOwnership(home, bob))
            val handed = read("households/$home")
            assertTrue(handed.contains("createdBy")) // emptied, not removed: the rules refuse the removal
            assertNull(handed["createdBy"])

            signIn("Bob")
            assertEquals(Transfer.Transferred, households.transferOwnership(home, ann))
            assertEquals(ann, read("households/$home")["ownerUid"])
            assertNull(read("households/$home")["createdBy"])
        }

    @Test
    fun aTransferByAPlainMemberOrANonMemberOrToANonMemberOrToTheOwnerIsRefusedAndWritesNothing() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))
            val roles =
                mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob"), cat to listOf("member", "Cat"))

            signIn("Bob") // a plain member: to themselves, to another member, and to the owner
            assertEquals(Transfer.NotOwner, households.transferOwnership(home, bob))
            assertEquals(Transfer.NotOwner, households.transferOwnership(home, cat))
            assertEquals(Transfer.NotOwner, households.transferOwnership(home, ann))
            val dan = signIn("Dan") // not a member: the household read is refused
            assertEquals(Transfer.NotOwner, households.transferOwnership(home, dan))
            assertEquals(Transfer.NotOwner, households.transferOwnership(home, bob))

            signIn("Ann")
            assertEquals(Transfer.NotTransferable, households.transferOwnership(home, dan)) // not a member
            assertEquals(Transfer.NotTransferable, households.transferOwnership(home, ann)) // the owner already
            removeMember(home, cat) // Cat was removed: a member no longer
            assertEquals(Transfer.NotTransferable, households.transferOwnership(home, cat))
            assertEquals(ann, read("households/$home")["ownerUid"])
            assertEquals(roles - cat, members(home))
        }

    @Test
    fun aTransferWhoseBatchIsDeniedReadsAgainAndEndsAsNotOwner() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))
            signIn("Ann")
            names.onSave = {
                // between the transfer's household read and its batch: Ann hands the household to Cat on another device
                val db = session.firestore()
                db
                    .batch()
                    .update(db.document("households/$home"), "ownerUid", cat)
                    .update(db.document("households/$home/members/$ann"), "role", "member")
                    .update(db.document("households/$home/members/$cat"), "role", "owner")
                    .commit()
                    .await()
            }

            assertEquals(Transfer.NotOwner, households.transferOwnership(home, bob)) // denied batch, then the read
            assertEquals(cat, read("households/$home")["ownerUid"])
            val roles =
                mapOf(ann to listOf("member", "Ann"), bob to listOf("member", "Bob"), cat to listOf("owner", "Cat"))
            assertEquals(roles, members(home))
        }

    @Test
    fun aTransferSignedOutOrWhileASignOutTerminatesTheInstanceFailsAndWritesNothing() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))

            signIn("Ann")
            session.firestore().terminate().await() // the first step of a sign-out's clear(), not finished yet
            assertEquals(Transfer.Failed, households.transferOwnership(home, bob)) // not NotOwner: the read fails
            auth.signOut()
            assertEquals(Transfer.Failed, households.transferOwnership(home, bob))

            signIn("Ann")
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob")), members(home))
        }
}
