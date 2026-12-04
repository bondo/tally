package dk.bjarkebjarke.tally.domain.household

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

/**
 * M1-18, M1-100 (PLAN 3, P2, P9): what the caller's `users/{uid}` decides before a create or join batch, and what the
 * join screen shows for an invite the rules let the caller read. M1-31.2 (PLAN 3.1 Leave, ADR 0002 (e)): who may leave,
 * and how the leaver's invite deletes split into pages and the batch.
 */
class HouseholdsTest :
    FunSpec({
        test("a set householdId stops the batch whatever the name: one household per user") {
            checkAll(Arb.string(), Arb.string().orNull()) { householdId, name ->
                membership(householdId, name) { error("no batch") } shouldBe Membership.AlreadyInHousehold
            }
        }

        test("in no household, a missing name stops it and a saved one is the new member doc's displayName") {
            membership(null, null) { error("no batch") } shouldBe Membership.Failed
            checkAll(Arb.string()) { name ->
                membership(null, name) { Membership.Member(householdId = it) } shouldBe Membership.Member(name)
                membership(null, name) { Membership.InviteUnusable } shouldBe Membership.InviteUnusable
            }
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

        test("a denied try is tried again, up to 3 tries in all; the first that ends is the outcome") {
            LEAVE_ATTEMPTS shouldBe 3 // pinned: the property below takes the count from the constant
            var calls = 0
            leaveTries { if (++calls < 3) null else Leaving.Left } shouldBe Leaving.Left // two denied, then left
            val outcomes = Arb.element(Leaving.Left, Leaving.Owner, Leaving.NotMember, Leaving.Failed)
            checkAll(Arb.int(0..LEAVE_ATTEMPTS + 2), outcomes) { denials, outcome ->
                var tries = 0
                val result =
                    leaveTries {
                        tries++
                        if (tries <= denials) null else outcome
                    }
                result shouldBe (if (denials < LEAVE_ATTEMPTS) outcome else Leaving.Failed)
                tries shouldBe minOf(denials + 1, LEAVE_ATTEMPTS)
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
    })

private const val YEAR_2100_MS = 4_102_444_800_000L
