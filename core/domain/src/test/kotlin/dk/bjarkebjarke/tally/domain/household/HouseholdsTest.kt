package dk.bjarkebjarke.tally.domain.household

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.CancellationException

// trace: M2-175.1

/**
 * M1-18, M1-100 (PLAN 3, P2): what the caller's `users/{uid}` decides before a create or join batch, and what the
 * join screen shows for an invite the rules let the caller read. M1-31.2 (PLAN 3.1 Leave, ADR 0002 (e)): who may leave,
 * and how the leaver's invite deletes split into pages and the batch. M1-31.3 (PLAN 3.1 Remove member): who may remove
 * whom, and the removed member's split. M1-31.4 (PLAN 3.1 Transfer ownership): who may hand the household to whom.
 * M1-31.5 (PLAN 3.1 Delete household): who may delete it.
 */
class HouseholdsTest :
    FunSpec({
        test("a set householdId is refused whatever the name: one household per user") {
            checkAll(Arb.string(), Arb.string().orNull()) { householdId, name ->
                membershipRefusal(householdId, name) shouldBe Membership.AlreadyInHousehold
            }
        }

        test("in no household, a missing name fails and a saved one is not refused") {
            membershipRefusal(null, null) shouldBe Membership.Failed
            checkAll(Arb.string()) { name -> membershipRefusal(null, name) shouldBe null }
        }

        test("an invite is open with its stored household name only while it expires after now (P2)") {
            checkAll(Arb.string(), Arb.long(0L..YEAR_2100_MS), Arb.long(1L..YEAR_2100_MS)) { name, now, by ->
                inviteLookup(name, now + by, now) shouldBe InviteLookup.Open(name)
                inviteLookup(name, now, now) shouldBe InviteLookup.Unusable
                inviteLookup(name, now - by, now) shouldBe InviteLookup.Unusable
            }
        }

        test("an invite without its household name or expiry is unusable, whatever the time") {
            checkAll(Arb.string(), Arb.long(0L..YEAR_2100_MS), Arb.long(0L..YEAR_2100_MS)) { name, expiresAt, now ->
                inviteLookup(null, expiresAt, now) shouldBe InviteLookup.Unusable
                inviteLookup(name, null, now) shouldBe InviteLookup.Unusable
            }
        }

        test("only a member of a live household who does not own it may leave; otherwise nothing is written") {
            checkAll(Arb.string(), Arb.string(), Arb.string()) { uid, owner, name ->
                leaveRefusal(HouseholdState.Live(name, uid), uid) shouldBe Leaving.Owner
                leaveRefusal(HouseholdState.Live(name, owner), uid) shouldBe (if (owner == uid) Leaving.Owner else null)
                leaveRefusal(HouseholdState.Gone, uid) shouldBe Leaving.NotMember
                leaveRefusal(HouseholdState.Failed, uid) shouldBe Leaving.Failed
            }
        }

        test("only the owner of a live household removes, and not themselves; otherwise nothing is written") {
            checkAll(Arb.string(), Arb.string(), Arb.string(), Arb.string()) { uid, owner, target, name ->
                removalRefusal(HouseholdState.Live(name, uid), uid, target) shouldBe
                    (if (target == uid) Removal.NotRemovable else null)
                removalRefusal(HouseholdState.Live(name, owner), uid, target) shouldBe
                    when {
                        owner != uid -> Removal.NotOwner
                        target == uid -> Removal.NotRemovable
                        else -> null
                    }
                removalRefusal(HouseholdState.Gone, uid, target) shouldBe Removal.NotOwner
                removalRefusal(HouseholdState.Failed, uid, target) shouldBe Removal.Failed
            }
        }

        test("only the owner of a live household transfers it, and not to themselves; otherwise nothing is written") {
            checkAll(Arb.string(), Arb.string(), Arb.string(), Arb.string()) { uid, owner, newOwner, name ->
                transferRefusal(HouseholdState.Live(name, uid), uid, uid) shouldBe Transfer.NotTransferable
                transferRefusal(HouseholdState.Live(name, uid), uid, newOwner) shouldBe
                    (if (newOwner == uid) Transfer.NotTransferable else null)
                transferRefusal(HouseholdState.Live(name, owner), uid, newOwner) shouldBe
                    when {
                        owner != uid -> Transfer.NotOwner
                        newOwner == uid -> Transfer.NotTransferable
                        else -> null
                    }
                transferRefusal(HouseholdState.Gone, uid, newOwner) shouldBe Transfer.NotOwner
                transferRefusal(HouseholdState.Failed, uid, newOwner) shouldBe Transfer.Failed
            }
        }

        test("a plain member's transfer to themselves is the owner's to refuse first: NotOwner") {
            transferRefusal(HouseholdState.Live("Home", "ann"), "bob", "bob") shouldBe Transfer.NotOwner
            transferRefusal(HouseholdState.Live("Home", "ann"), "ann", "bob") shouldBe null
        }

        test("only the owner of a live household deletes it; otherwise nothing is written") {
            checkAll(Arb.string(), Arb.string(), Arb.string()) { uid, owner, name ->
                deletionRefusal(HouseholdState.Live(name, uid), uid) shouldBe null
                deletionRefusal(HouseholdState.Live(name, owner), uid) shouldBe
                    (if (owner == uid) null else Deletion.NotOwner)
                deletionRefusal(HouseholdState.Gone, uid) shouldBe Deletion.NotOwner // a tombstone too
                deletionRefusal(HouseholdState.Failed, uid) shouldBe Deletion.Failed
            }
        }

        // trace: M2-147
        test("a denied unshare ends only when the person is a member again or the household is gone (#1191)") {
            checkAll(Arb.string(), Arb.string()) { name, owner ->
                unshareEnds(HouseholdState.Live(name, owner), memberAgain = true) shouldBe true
                unshareEnds(HouseholdState.Live(name, owner), memberAgain = false) shouldBe false // a list changed
            }
            unshareEnds(HouseholdState.Gone, memberAgain = false) shouldBe true
            unshareEnds(HouseholdState.Gone, memberAgain = true) shouldBe true
            unshareEnds(HouseholdState.Failed, memberAgain = false) shouldBe false
            unshareEnds(HouseholdState.Failed, memberAgain = true) shouldBe false // not known to be live
        }

        test("a denied try is tried again, up to 3 tries in all; the first that ends is the outcome") {
            WRITE_ATTEMPTS shouldBe 3 // pinned: the property below takes the count from the constant
            var calls = 0
            writeTries(Leaving.Failed) { if (++calls < 3) null else Leaving.Left } shouldBe Leaving.Left
            val leaving = Arb.element(Leaving.Left, Leaving.Owner, Leaving.NotMember, Leaving.Failed)
            val removal = Arb.element(Removal.Removed, Removal.NotOwner, Removal.NotRemovable, Removal.Failed)
            val transfer =
                Arb.element(Transfer.Transferred, Transfer.NotOwner, Transfer.NotTransferable, Transfer.Failed)
            val deletion = Arb.element(Deletion.Deleted, Deletion.NotOwner, Deletion.Failed)
            val tried =
                listOf(
                    leaving to Leaving.Failed,
                    removal to Removal.Failed,
                    transfer to Transfer.Failed,
                    deletion to Deletion.Failed,
                )
            for ((outcomes, failed) in tried) {
                checkAll(Arb.int(0..WRITE_ATTEMPTS + 2), outcomes) { denials, outcome ->
                    var tries = 0
                    val result =
                        writeTries(failed) {
                            tries++
                            if (tries <= denials) null else outcome
                        }
                    result shouldBe (if (denials < WRITE_ATTEMPTS) outcome else failed)
                    tries shouldBe minOf(denials + 1, WRITE_ATTEMPTS)
                }
            }
        }

        // trace: M2-173.1
        test("a denied unshare is tried again, up to 3 tries in all, and the last denial is the answer") {
            checkAll(Arb.int(0..WRITE_ATTEMPTS + 2)) { denials ->
                var tries = 0
                val denied = triesUntilAllowed { if (++tries <= denials) "denial $tries" else null }
                denied shouldBe (if (denials < WRITE_ATTEMPTS) null else "denial $WRITE_ATTEMPTS")
                tries shouldBe minOf(denials + 1, WRITE_ATTEMPTS)
            }
        }

        // trace: M2-173.1
        test("an unshare that fails for another reason, or is given up on, is not tried again") {
            for (end in listOf(IllegalStateException("no connection"), CancellationException("given up"))) {
                var tries = 0
                val thrown =
                    shouldThrowAny {
                        triesUntilAllowed {
                            if (++tries == 2) throw end
                            "denied"
                        }
                    }
                thrown shouldBe end
                tries shouldBe 2
            }
        }

        test("each invite is deleted once, at most the limit in the batch and the rest first in pages of up to 10") {
            checkAll(Arb.list(Arb.string(), 0..45), Arb.int(0..12)) { codes, limit ->
                val split = inviteDeletes(codes, limit)
                split.pages.flatten() + split.inBatch shouldBe codes
                split.inBatch.size shouldBe minOf(codes.size, limit)
                split.pages.all { it.size in 1..INVITE_PAGE } shouldBe true
                split.pages.size shouldBe (codes.size - split.inBatch.size + INVITE_PAGE - 1) / INVITE_PAGE
            }
        }

        test("Leave keeps 8 of the leaver's invites in its batch (ADR 0002 (e))") {
            val codes = List(25) { "c$it" }
            inviteDeletes(codes, LEAVE_BATCH_INVITES) shouldBe
                InviteDeletes(listOf(codes.take(10), codes.subList(10, 17)), codes.drop(17))
            inviteDeletes(codes.take(8), LEAVE_BATCH_INVITES) shouldBe InviteDeletes(emptyList(), codes.take(8))
            inviteDeletes(emptyList(), LEAVE_BATCH_INVITES) shouldBe InviteDeletes(emptyList(), emptyList())
        }

        test("Remove member keeps 6 of the removed member's invites in its batch (ADR 0002 (e))") {
            val codes = List(17) { "c$it" }
            inviteDeletes(codes, REMOVE_BATCH_INVITES) shouldBe
                InviteDeletes(listOf(codes.take(10), codes.subList(10, 11)), codes.drop(11))
            inviteDeletes(codes.take(6), REMOVE_BATCH_INVITES) shouldBe InviteDeletes(emptyList(), codes.take(6))
        }
    })

private const val YEAR_2100_MS = 4_102_444_800_000L
