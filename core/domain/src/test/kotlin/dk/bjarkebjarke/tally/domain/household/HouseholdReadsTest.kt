package dk.bjarkebjarke.tally.domain.household

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

/** M1-101 (PLAN 3.1 Reads, Expired invites): how the household screen reads the household doc and its invites. */
class HouseholdReadsTest :
    FunSpec({
        test("a live household doc shows its name and owner") {
            checkAll(Arb.string(minSize = 1), Arb.string()) { name, ownerUid ->
                householdState(false, name, ownerUid) shouldBe HouseholdState.Live(name, ownerUid)
            }
        }

        test("a tombstone is gone whatever its fields") {
            checkAll(Arb.string().orNull(), Arb.string().orNull()) { name, ownerUid ->
                householdState(true, name, ownerUid) shouldBe HouseholdState.Gone
            }
        }

        test("a doc without deleted, a name or an owner shows nothing: the rules' field validation allows none") {
            checkAll(Arb.string().orNull(), Arb.string().orNull()) { name, ownerUid ->
                householdState(null, name, ownerUid) shouldBe HouseholdState.Failed
            }
            checkAll(Arb.string()) { value ->
                householdState(false, null, value) shouldBe HouseholdState.Failed
                householdState(false, "", value) shouldBe HouseholdState.Failed
                householdState(false, value, null) shouldBe HouseholdState.Failed
            }
        }

        test("an invite is open while it expires after now and expired from then on, as the join screen counts") {
            checkAll(Arb.long(0L..YEAR_2100_MS), Arb.long(1L..YEAR_2100_MS)) { now, by ->
                val (later, atNow, earlier) = listOf(now + by, now, now - by).map { OpenInvite("c$it", "u", it) }
                splitAtExpiry(listOf(later, atNow, earlier), now) shouldBe Pair(listOf(later), listOf(atNow, earlier))
                inviteLookup("Home", later.expiresAtMs, now) shouldBe InviteLookup.Open("Home")
                inviteLookup("Home", atNow.expiresAtMs, now) shouldBe InviteLookup.Unusable
            }
        }

        test("the split keeps every invite once, in the order given") {
            val invite = Arb.long(0L..YEAR_2100_MS).map { OpenInvite("c$it", "u", it) }
            checkAll(Arb.list(invite, 0..8), Arb.long(0L..YEAR_2100_MS)) { invites, now ->
                val (open, expired) = splitAtExpiry(invites, now)
                open shouldContainExactly invites.filter { it.expiresAtMs > now }
                expired shouldContainExactly invites.filter { it.expiresAtMs <= now }
            }
        }
    })

private const val YEAR_2100_MS = 4_102_444_800_000L
