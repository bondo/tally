package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

private const val ME = "me"
private const val HOME = "home"
private val uids = Arb.element(ME, "owner")
private val ids = Arb.element(HOME, "away")
private val docs: Arb<HouseholdDoc> =
    Arb.choice(Arb.constant(HouseholdDoc.Live), Arb.constant(HouseholdDoc.Refused), uids.map(HouseholdDoc::Tombstone))
private val anyFacts: Arb<HouseholdFacts> =
    Arb.choice(
        Arb.constant(HouseholdFacts.NoHousehold),
        Arb.bind(ids, Arb.boolean(), docs, HouseholdFacts::InHousehold),
    )
private val copies = Arb.bind(ids, Arb.element("Home", "Away"), ::HouseholdNameCopy).orNull()

/** The server side of one user, [facts] as the self-heal reads them; [calls] in order. */
private class FakeStart(
    var facts: HouseholdFacts?,
    var clears: Boolean = true,
    var uid: String? = ME,
    val hangs: Boolean = false,
) : HouseholdStart {
    val calls = mutableListOf<String>()

    override fun signedInUid() = uid

    override suspend fun read(uid: String): HouseholdFacts? {
        calls += "read $uid"
        if (hangs) awaitCancellation()
        return facts
    }

    override suspend fun clear(uid: String): Boolean {
        calls += "clear $uid"
        if (clears) facts = HouseholdFacts.NoHousehold
        return clears
    }
}

private class FakeNames(
    var saved: HouseholdNameCopy? = HouseholdNameCopy(HOME, "Home"),
) : HouseholdNameStore {
    override suspend fun copy() = saved

    override suspend fun save(copy: HouseholdNameCopy) {
        saved = copy
    }

    override suspend fun delete() {
        saved = null
    }
}

private fun removed(ownMemberDoc: Boolean = false) =
    HouseholdFacts.InHousehold(HOME, ownMemberDoc, HouseholdDoc.Refused)

private fun tombstone(
    ownMemberDoc: Boolean,
    ownerUid: String = "owner",
) = HouseholdFacts.InHousehold(HOME, ownMemberDoc, HouseholdDoc.Tombstone(ownerUid))

@OptIn(ExperimentalCoroutinesApi::class)
class SelfHealTest :
    FunSpec({
        test("only a removal or another owner's tombstone raises a notice, with the name of a copy of that household") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val step = selfHealStep(uid, facts, copy)
                val stale = facts as? HouseholdFacts.InHousehold
                val name = copy?.takeIf { it.householdId == stale?.householdId }?.name
                val household = stale?.household
                val expected =
                    when {
                        household == HouseholdDoc.Refused && !stale.ownMemberDoc -> {
                            HouseholdNotice.Removed(name)
                        }

                        household is HouseholdDoc.Tombstone && household.ownerUid != uid -> {
                            HouseholdNotice.HouseholdDeleted(name)
                        }

                        else -> {
                            null
                        }
                    }
                step.notice shouldBe expected
            }
        }

        test("householdId is cleared only with a notice and once the own member doc is gone (M1-08)") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val step = selfHealStep(uid, facts, copy)
                step.clear shouldBe
                    (step.notice != null && (facts as? HouseholdFacts.InHousehold)?.ownMemberDoc == false)
            }
        }

        test("the tombstone's own owner gets no notice and no clear, whatever is left (M1-31 resumes the cleanup)") {
            checkAll(Arb.boolean(), copies) { ownMemberDoc, copy ->
                selfHealStep(ME, tombstone(ownMemberDoc, ownerUid = ME), copy) shouldBe
                    SelfHealStep(null, clear = false)
            }
        }

        test("a removal clears householdId, then moves the copy's name into the notice and deletes the copy (P8)") {
            runTest {
                val start = FakeStart(removed())
                val names = FakeNames()
                val notices = SelfHealNotices(start, names)
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                start.calls shouldBe listOf("read $ME", "clear $ME")
                names.saved shouldBe null
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home") // until acknowledged
                start.calls.size shouldBe 2 // a finished self-heal does not run again
                notices.acknowledge()
                notices.pending().first() shouldBe null
            }
        }

        test("a copy of another household gives the notice without a name, and the removal deletes it too") {
            runTest {
                val names = FakeNames(HouseholdNameCopy("away", "Away"))
                SelfHealNotices(FakeStart(removed()), names).pending().first() shouldBe HouseholdNotice.Removed(null)
                names.saved shouldBe null
                val tombstone = FakeStart(tombstone(ownMemberDoc = false))
                SelfHealNotices(tombstone, FakeNames(null)).pending().first() shouldBe
                    HouseholdNotice.HouseholdDeleted(null)
            }
        }

        test("a removal whose clear fails raises nothing, keeps the copy and is tried again") {
            runTest {
                val start = FakeStart(removed(), clears = false)
                val names = FakeNames()
                val notices = SelfHealNotices(start, names)
                notices.pending().first() shouldBe null
                names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                start.clears = true
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                start.calls shouldBe listOf("read $ME", "clear $ME", "read $ME", "clear $ME")
            }
        }

        test(
            "under a tombstone after the cleanup HH-06 carries the name, the clear runs and the copy stays to the end",
        ) {
            runTest {
                val start = FakeStart(tombstone(ownMemberDoc = false))
                val names = FakeNames()
                val notices = SelfHealNotices(start, names)
                notices.pending().first() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                start.calls shouldBe listOf("read $ME", "clear $ME")
                names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                notices.acknowledge()
                names.saved shouldBe null
                notices.pending().first() shouldBe null
            }
        }

        test("under a tombstone with the own member doc left HH-06 is raised and householdId kept for the next start") {
            runTest {
                val start = FakeStart(tombstone(ownMemberDoc = true))
                SelfHealNotices(start, FakeNames()).pending().first() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                start.calls shouldBe listOf("read $ME")
                start.clears = false // the rules refuse a clear there; a refused one after the cleanup is shown anyway
                start.facts = tombstone(ownMemberDoc = false)
                SelfHealNotices(start, FakeNames()).pending().first() shouldBe HouseholdNotice.HouseholdDeleted("Home")
            }
        }

        test("no household, a live one, the owner's own tombstone or a failed read: no notice, nothing written") {
            runTest {
                val live = HouseholdFacts.InHousehold(HOME, true, HouseholdDoc.Live)
                val owner = tombstone(ownMemberDoc = true, ownerUid = ME)
                for (facts in listOf(HouseholdFacts.NoHousehold, live, owner, removed(ownMemberDoc = true), null)) {
                    val start = FakeStart(facts)
                    val names = FakeNames()
                    SelfHealNotices(start, names).pending().first() shouldBe null
                    start.calls shouldBe listOf("read $ME")
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                }
            }
        }

        test("a failed read is tried again at the next collection, a hung one gives up after the time limit") {
            runTest {
                val start = FakeStart(null)
                val notices = SelfHealNotices(start, FakeNames())
                notices.pending().first() shouldBe null
                start.facts = removed()
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                val hung = FakeStart(removed(), hangs = true)
                SelfHealNotices(hung, FakeNames()).pending().first() shouldBe null
                currentTime shouldBe SelfHealNotices.TIMEOUT_MS
                hung.calls shouldBe listOf("read $ME")
            }
        }

        test("signed out reads nothing, and a notice is only ever the signed-in user's") {
            runTest {
                val start = FakeStart(removed(), uid = null)
                val notices = SelfHealNotices(start, FakeNames())
                notices.pending().first() shouldBe null
                start.calls shouldBe emptyList()
                start.uid = ME
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                start.uid = "other"
                start.facts = HouseholdFacts.NoHousehold
                notices.pending().first() shouldBe null
                start.uid = ME
                notices.pending().first() shouldBe null // their removal was cleared: nothing left
            }
        }
    })
