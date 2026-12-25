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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val ME = "me"
private const val HOME = "home"
private val READ_TWICE = List(2) { "read $ME" } // a notice needs both reads (M2-46)
private val uids = Arb.element(ME, "owner")
private val ids = Arb.element(HOME, "away")
private val docs: Arb<HouseholdDoc> =
    Arb.choice(uids.map(HouseholdDoc::Live), Arb.constant(HouseholdDoc.Refused), uids.map(HouseholdDoc::Tombstone))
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
    val deletes: Boolean = true,
    var hangs: Set<String> = emptySet(), // calls that never return: read, clear, delete, markers, cleanup, unshare
    var readGate: CompletableDeferred<Unit>? = null,
) : HouseholdStart {
    val calls = mutableListOf<String>()

    /** The answers of the next reads, before [facts] again: a change between two reads, or a read that failed. */
    val answers = ArrayDeque<HouseholdFacts?>()
    var deletesMarkers = true
    var cleansUp = true
    var unshares = true
    var deletesInvites = true
    var markerGate: CompletableDeferred<Unit>? = null

    override fun signedInUid() = uid

    override suspend fun read(uid: String): HouseholdFacts? {
        calls += "read $uid"
        if ("read" in hangs) awaitCancellation()
        readGate?.await()
        return if (answers.isEmpty()) facts else answers.removeFirst()
    }

    override suspend fun clear(uid: String): Boolean {
        calls += "clear $uid"
        if ("clear" in hangs) awaitCancellation()
        if (clears) facts = HouseholdFacts.NoHousehold
        return clears
    }

    override suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ): Boolean {
        calls += "delete $uid $householdId"
        if ("delete" in hangs) awaitCancellation()
        if (deletes) facts = (facts as? HouseholdFacts.InHousehold)?.copy(ownMemberDoc = false) ?: facts
        return deletes
    }

    override suspend fun deleteOwnInvites(
        uid: String,
        householdId: String,
    ): Boolean {
        calls += "invites $uid $householdId"
        if ("invites" in hangs) awaitCancellation()
        return deletesInvites
    }

    override suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ): Boolean {
        calls += "markers $uid $householdId"
        if ("markers" in hangs) awaitCancellation()
        try {
            markerGate?.await()
        } catch (cancelled: CancellationException) {
            calls += "markers cancelled" // R1-03: shows a sign-out's cancel reached the delete
            throw cancelled
        }
        return deletesMarkers
    }

    override suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ): Boolean {
        calls += "cleanup $uid $householdId"
        if ("cleanup" in hangs) awaitCancellation()
        if (cleansUp) facts = (facts as? HouseholdFacts.InHousehold)?.copy(ownMemberDoc = false) ?: facts
        return cleansUp
    }

    override suspend fun unshareOwnLists(
        uid: String,
        householdId: String,
    ): Boolean {
        calls += "unshare $uid $householdId"
        if ("unshare" in hangs) awaitCancellation()
        return unshares
    }
}

private class FakeNames(
    var saved: HouseholdNameCopy? = HouseholdNameCopy(HOME, "Home"),
) : HouseholdNameStore {
    override suspend fun copy() = saved

    override suspend fun save(copy: HouseholdNameCopy) {
        saved = copy
    }

    override suspend fun delete(): Boolean {
        saved = null
        return true
    }
}

/** OK on the notice shown, if any. */
private suspend fun SelfHealNotices.acknowledge() {
    pending().first()?.let { acknowledge(it) }
}

private fun removed(ownMemberDoc: Boolean = false) =
    HouseholdFacts.InHousehold(HOME, ownMemberDoc, HouseholdDoc.Refused)

private fun tombstone(
    ownMemberDoc: Boolean,
    ownerUid: String = "owner",
) = HouseholdFacts.InHousehold(HOME, ownMemberDoc, HouseholdDoc.Tombstone(ownerUid))

// trace: M2-22 HH-06.1 HH-06.6
// trace: M2-23

@OptIn(ExperimentalCoroutinesApi::class)
class SelfHealTest :
    FunSpec({
        test("a removal is a refused read without the own member doc, HH-06 another owner's tombstone (P8, HH-06)") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val notice = selfHealStep(uid, facts, copy).notice
                val stale = facts as? HouseholdFacts.InHousehold
                (notice is HouseholdNotice.Removed) shouldBe
                    (stale?.household == HouseholdDoc.Refused && !stale.ownMemberDoc)
                (notice is HouseholdNotice.HouseholdDeleted) shouldBe
                    (stale?.household.let { it is HouseholdDoc.Tombstone && it.ownerUid != uid })
            }
        }

        test("a notice carries a name exactly when the copy is of the stale household: the copy's") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val notice = selfHealStep(uid, facts, copy).notice
                val sameHousehold =
                    copy != null && copy.householdId == (facts as? HouseholdFacts.InHousehold)?.householdId
                if (notice != null) notice.householdName shouldBe if (sameHousehold) copy.name else null
            }
        }

        test("a notice or the owner's cleanup clears; P6 deletes the own member doc first, under another's tombstone") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val step = selfHealStep(uid, facts, copy)
                val stale = facts as? HouseholdFacts.InHousehold
                step.clear shouldBe (step.notice != null || step.cleanUpIn != null) // or written without a notice
                step.unshareIn shouldBe stale?.householdId?.takeIf { step.clear } // every clear unshares first
                val othersTombstone = stale?.household.let { it is HouseholdDoc.Tombstone && it.ownerUid != uid }
                step.deleteOwnMemberIn shouldBe stale?.takeIf { othersTombstone && it.ownMemberDoc }?.householdId
                // so the clear never runs while the own member doc stays (M1-08)
                val deletesOwn = step.deleteOwnMemberIn != null || step.cleanUpIn != null
                if (step.clear) (stale?.ownMemberDoc == false || deletesOwn) shouldBe true
            }
        }

        test("under another owner's tombstone the own invites are deleted, member doc or not; nowhere else (#281)") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val step = selfHealStep(uid, facts, copy)
                val stale = facts as? HouseholdFacts.InHousehold
                val othersTombstone = stale?.household.let { it is HouseholdDoc.Tombstone && it.ownerUid != uid }
                step.deleteInvitesIn shouldBe stale?.householdId?.takeIf { othersTombstone }
                if (step.deleteInvitesIn != null) step.clear shouldBe true // the clear follows the invites
            }
        }

        test("the owner of a live household deletes its leftover markers, with no notice; nobody else does") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val step = selfHealStep(uid, facts, copy)
                val stale = facts as? HouseholdFacts.InHousehold
                val owns = stale?.household.let { it is HouseholdDoc.Live && it.ownerUid == uid }
                step.deleteMarkersIn shouldBe stale?.householdId?.takeIf { owns }
                if (owns) step shouldBe SelfHealStep(null, clear = false, deleteMarkersIn = stale?.householdId)
            }
        }

        test("the tombstone's own owner resumes the cleanup and then clears, with no notice; nobody else does") {
            checkAll(uids, anyFacts, copies) { uid, facts, copy ->
                val step = selfHealStep(uid, facts, copy)
                val stale = facts as? HouseholdFacts.InHousehold
                val owns = stale?.household.let { it is HouseholdDoc.Tombstone && it.ownerUid == uid }
                step.cleanUpIn shouldBe stale?.householdId?.takeIf { owns }
                val id = stale?.householdId
                if (owns) step shouldBe SelfHealStep(null, clear = true, cleanUpIn = id, unshareIn = id)
            }
        }

        test("the tombstone owner's start resumes the cleanup, unshares, clears, deletes the copy at once, no HH-06") {
            runTest {
                for (left in listOf(false, true)) { // the cleanup reached the owner's member doc already, or not
                    val start = FakeStart(tombstone(ownMemberDoc = left, ownerUid = ME))
                    val names = FakeNames()
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    notices.startCheck() shouldBe null
                    start.calls shouldBe listOf("read $ME", "cleanup $ME $HOME", "unshare $ME $HOME", "clear $ME")
                    start.facts shouldBe HouseholdFacts.NoHousehold
                    names.saved shouldBe null
                    notices.startCheck() shouldBe null // finished: not again in this process
                    notices.acknowledge() // nothing pending: nothing written
                    start.calls.size shouldBe 4
                }
            }
        }

        test("a cleanup, unshare or clear that fails or hangs keeps householdId and the copy; the next one resumes") {
            runTest {
                for (failing in listOf("cleanup", "unshare", "clear")) {
                    for (hangs in listOf(false, true)) {
                        val start = FakeStart(tombstone(ownMemberDoc = true, ownerUid = ME))
                        if (hangs) start.hangs = setOf(failing)
                        when (failing) {
                            "cleanup" -> start.cleansUp = false
                            "unshare" -> start.unshares = false
                            else -> start.clears = false
                        }
                        val names = FakeNames()
                        val notices = SelfHealNotices(start, names, backgroundScope)
                        val before = currentTime
                        notices.startCheck() shouldBe null
                        // the cleanup, unshare and clear share one bound: a hang in any waits timeoutMs in all
                        currentTime - before shouldBe if (hangs) SelfHealNotices.TIMEOUT_MS else 0L
                        val all = listOf("read $ME", "cleanup $ME $HOME", "unshare $ME $HOME", "clear $ME")
                        val tried = all.take(all.indexOfFirst { it.startsWith(failing) } + 1) // none after it
                        start.calls shouldBe tried
                        (start.facts as HouseholdFacts.InHousehold).householdId shouldBe HOME // householdId kept
                        names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                        start.hangs = emptySet()
                        start.cleansUp = true
                        start.unshares = true
                        start.clears = true
                        notices.startCheck() shouldBe null
                        start.calls.drop(tried.size) shouldBe all
                        names.saved shouldBe null
                    }
                }
            }
        }

        test("the owner's start deletes the markers after its check, in the scope; one failed runs again") {
            runTest {
                val owner = HouseholdFacts.InHousehold(HOME, true, HouseholdDoc.Live(ME))
                val start = FakeStart(owner)
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope)
                notices.startCheck() shouldBe null
                start.calls shouldBe listOf("read $ME") // the check ended before the delete (#574)
                runCurrent()
                start.calls shouldBe listOf("read $ME", "markers $ME $HOME")
                notices.startCheck() shouldBe null // finished: not again in this process
                runCurrent()
                start.calls.size shouldBe 2
                for (hangs in listOf(false, true)) {
                    val failing = FakeStart(owner, hangs = if (hangs) setOf("markers") else emptySet())
                    failing.deletesMarkers = false
                    val again = SelfHealNotices(failing, FakeNames(), backgroundScope)
                    again.startCheck() shouldBe null
                    runCurrent()
                    if (hangs) testScheduler.advanceTimeBy(SelfHealNotices.TIMEOUT_MS + 1)
                    runCurrent()
                    failing.deletesMarkers = true
                    failing.hangs = emptySet()
                    again.startCheck() shouldBe null // the next start tries again
                    runCurrent()
                    again.startCheck() shouldBe null
                    runCurrent()
                    failing.calls shouldBe listOf("read $ME", "markers $ME $HOME", "read $ME", "markers $ME $HOME")
                }
            }
        }

        test("the check does not wait for a marker delete that is still running (#574)") {
            runTest {
                val owner = HouseholdFacts.InHousehold(HOME, true, HouseholdDoc.Live(ME))
                val gate = CompletableDeferred<Unit>()
                val start = FakeStart(owner).also { it.markerGate = gate }
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope)
                notices.startCheck() shouldBe null
                runCurrent()
                start.calls shouldBe listOf("read $ME", "markers $ME $HOME") // started, held at the gate
                notices.startCheck() shouldBe null // a collection while it runs still gets its value
                gate.complete(Unit)
                runCurrent()
                notices.startCheck() shouldBe null
                runCurrent()
                start.calls shouldBe listOf("read $ME", "markers $ME $HOME") // done: nothing again
            }
        }

        test("a sign-out's forget cancels a running marker delete; the next start deletes the markers") {
            runTest {
                val owner = HouseholdFacts.InHousehold(HOME, true, HouseholdDoc.Live(ME))
                val gate = CompletableDeferred<Unit>()
                val start = FakeStart(owner).also { it.markerGate = gate }
                val names = FakeNames()
                val notices = SelfHealNotices(start, names, backgroundScope)
                notices.startCheck() shouldBe null
                runCurrent()
                notices.forget() shouldBe true // does not wait for the delete
                names.saved shouldBe null
                runCurrent()
                start.calls shouldBe listOf("read $ME", "markers $ME $HOME", "markers cancelled")
                gate.complete(Unit)
                runCurrent()
                start.markerGate = null
                notices.startCheck() shouldBe null // the next start: read and delete again
                runCurrent()
                start.calls shouldBe
                    listOf("read $ME", "markers $ME $HOME", "markers cancelled", "read $ME", "markers $ME $HOME")
            }
        }

        // trace: M2-269.1.2 LIST-01.15
        test("held says what is pending, to the signed-in user alone, and runs no check") {
            runTest {
                val start = FakeStart(removed())
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope)
                notices.held.first() shouldBe null
                runCurrent()
                start.calls shouldBe emptyList()
                notices.startCheck()
                notices.held.first() shouldBe HouseholdNotice.Removed("Home")
                start.uid = "owner"
                notices.held.first() shouldBe null
                start.uid = null
                notices.held.first() shouldBe null
                start.calls shouldBe READ_TWICE
            }
        }

        test("a removal's notice takes the copy's name; its acknowledgement unshares, clears, deletes the copy (P8)") {
            runTest {
                val start = FakeStart(removed())
                val names = FakeNames()
                val notices = SelfHealNotices(start, names, backgroundScope)
                notices.startCheck() shouldBe HouseholdNotice.Removed("Home")
                start.calls shouldBe READ_TWICE // nothing written before the user saw it
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home") // until acknowledged
                // a process ended before the acknowledgement leaves all for the next start, name included
                SelfHealNotices(start, names, backgroundScope).startCheck() shouldBe
                    HouseholdNotice.Removed("Home")
                notices.acknowledge()
                // the fifth read is the acknowledgement's own (#1240)
                start.calls shouldBe READ_TWICE + READ_TWICE + listOf("read $ME", "unshare $ME $HOME", "clear $ME")
                names.saved shouldBe null
                notices.startCheck() shouldBe null
                notices.acknowledge(HouseholdNotice.Removed("Home")) // nothing pending: nothing read or written
                start.calls.size shouldBe 7
            }
        }

        test("a clear that fails or hangs at the acknowledgement keeps the copy, and the next start tries again") {
            runTest {
                for (hangs in listOf(false, true)) {
                    val start = FakeStart(removed(), clears = false, hangs = if (hangs) setOf("clear") else emptySet())
                    val names = FakeNames()
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    notices.startCheck() shouldBe HouseholdNotice.Removed("Home")
                    notices.acknowledge()
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                    notices.startCheck() shouldBe null // seen: not again in this process
                    start.clears = true
                    SelfHealNotices(start, names, backgroundScope).startCheck() shouldBe
                        HouseholdNotice.Removed("Home")
                }
            }
        }

        test("HH-06 carries the name; its acknowledgement unshares, deletes a member doc left (P6), clears") {
            runTest {
                for (left in listOf(false, true)) {
                    val start = FakeStart(tombstone(ownMemberDoc = left))
                    val names = FakeNames()
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    notices.startCheck() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                    start.calls shouldBe READ_TWICE // nothing written before the user saw it
                    notices.acknowledge()
                    val p6 = if (left) listOf("delete $ME $HOME") else emptyList()
                    // the invites go before the member doc, and also when it is already gone (#281)
                    start.calls shouldBe
                        READ_TWICE + listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME") + p6 + "clear $ME"
                    start.facts shouldBe HouseholdFacts.NoHousehold
                    names.saved shouldBe null
                    notices.startCheck() shouldBe null
                }
            }
        }

        test("a crash between P6's delete and the clear keeps the copy; the next start raises HH-06 and clears") {
            runTest {
                val start = FakeStart(tombstone(ownMemberDoc = true), clears = false) // the process ends there
                val names = FakeNames()
                val notices = SelfHealNotices(start, names, backgroundScope)
                notices.startCheck() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                start.calls.clear()
                notices.acknowledge()
                start.calls shouldBe
                    listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME", "delete $ME $HOME", "clear $ME")
                start.facts shouldBe tombstone(ownMemberDoc = false)
                names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                start.clears = true
                val next = SelfHealNotices(start, names, backgroundScope)
                next.startCheck() shouldBe HouseholdNotice.HouseholdDeleted("Home") // the name is still there
                start.calls.clear()
                next.acknowledge()
                // the delete is done: the unshare (of lists shared since, if any) and the clear
                start.calls shouldBe listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME", "clear $ME")
                start.facts shouldBe HouseholdFacts.NoHousehold
                names.saved shouldBe null
            }
        }

        test("a P6 delete that fails or hangs skips the clear and keeps the copy for the next start") {
            runTest {
                for (hangs in listOf(false, true)) {
                    val start =
                        FakeStart(
                            tombstone(ownMemberDoc = true),
                            deletes = false,
                            hangs = if (hangs) setOf("delete") else emptySet(),
                        )
                    val names = FakeNames()
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    notices.startCheck() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                    notices.acknowledge()
                    // M1-08 would refuse the clear
                    start.calls shouldBe
                        READ_TWICE + listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME", "delete $ME $HOME")
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                    SelfHealNotices(start, names, backgroundScope).startCheck() shouldBe
                        HouseholdNotice.HouseholdDeleted("Home")
                }
            }
        }

        test(
            "an invites delete that fails or hangs skips P6 and the clear and keeps the copy; the next start retries",
        ) {
            runTest {
                for (hangs in listOf(false, true)) {
                    val start =
                        FakeStart(tombstone(ownMemberDoc = true), hangs = if (hangs) setOf("invites") else emptySet())
                    start.deletesInvites = false
                    val names = FakeNames()
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    notices.startCheck() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                    start.calls.clear()
                    notices.acknowledge()
                    start.calls shouldBe listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME") // no P6, no clear
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                    start.hangs = emptySet()
                    start.deletesInvites = true
                    val next = SelfHealNotices(start, names, backgroundScope)
                    next.startCheck() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                    start.calls.clear()
                    next.acknowledge()
                    start.calls shouldBe
                        listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME", "delete $ME $HOME", "clear $ME")
                    start.facts shouldBe HouseholdFacts.NoHousehold
                }
            }
        }

        // trace: M2-156.1
        test(
            "an unshare that fails or hangs skips P6 and the clear and keeps the copy; the next start unshares again",
        ) {
            runTest {
                for (facts in listOf(removed(), tombstone(ownMemberDoc = true))) {
                    for (hangs in listOf(false, true)) {
                        val start = FakeStart(facts, hangs = if (hangs) setOf("unshare") else emptySet())
                        start.unshares = false
                        val names = FakeNames()
                        val notices = SelfHealNotices(start, names, backgroundScope)
                        val notice = checkNotNull(notices.startCheck())
                        start.calls.clear()
                        notices.acknowledge()
                        start.calls shouldBe listOf("read $ME", "unshare $ME $HOME") // no shared list left behind
                        names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                        start.hangs = emptySet()
                        start.unshares = true
                        val next = SelfHealNotices(start, names, backgroundScope)
                        next.startCheck() shouldBe notice
                        start.calls.clear()
                        next.acknowledge()
                        start.calls.take(2) shouldBe listOf("read $ME", "unshare $ME $HOME")
                        start.calls.last() shouldBe "clear $ME"
                        start.facts shouldBe HouseholdFacts.NoHousehold
                        names.saved shouldBe null
                    }
                }
            }
        }

        test("another's live household, reads that disagree or a failed read: no notice, nothing written, copy kept") {
            runTest {
                val live = HouseholdFacts.InHousehold(HOME, true, HouseholdDoc.Live("owner"))
                for (facts in listOf(live, removed(ownMemberDoc = true), null)) {
                    val start = FakeStart(facts)
                    val names = FakeNames()
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    notices.startCheck() shouldBe null
                    start.calls shouldBe listOf("read $ME")
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                }
            }
        }

        test("#542: no household: no notice, no server write, and any copy left on the phone is deleted") {
            checkAll(copies) { copy ->
                runTest {
                    val start = FakeStart(HouseholdFacts.NoHousehold)
                    val names = FakeNames(copy)
                    SelfHealNotices(start, names, backgroundScope).startCheck() shouldBe null
                    start.calls shouldBe listOf("read $ME")
                    names.saved shouldBe null
                }
            }
        }

        test("#542: a clear that reached the server after the time limit leaves the copy until the next start") {
            runTest {
                val start = FakeStart(removed(), hangs = setOf("clear"))
                val names = FakeNames()
                SelfHealNotices(start, names, backgroundScope).run {
                    startCheck() shouldBe HouseholdNotice.Removed("Home")
                    acknowledge()
                }
                names.saved shouldBe HouseholdNameCopy(HOME, "Home") // no answer in time: kept
                start.facts = HouseholdFacts.NoHousehold // the server applied the clear all the same
                SelfHealNotices(start, names, backgroundScope).startCheck() shouldBe null
                names.saved shouldBe null
            }
        }

        test("a failed read is tried again at the next collection, a hung one gives up after the time limit") {
            runTest {
                val start = FakeStart(null)
                val names = FakeNames(HouseholdNameCopy("away", "Away")) // another household's: no name
                val notices = SelfHealNotices(start, names, backgroundScope)
                notices.startCheck() shouldBe null
                start.facts = removed()
                notices.startCheck() shouldBe HouseholdNotice.Removed(null)
                val hung = FakeStart(removed(), hangs = setOf("read"))
                SelfHealNotices(hung, FakeNames(), backgroundScope).startCheck() shouldBe null
                currentTime shouldBe SelfHealNotices.TIMEOUT_MS
            }
        }

        test("a check or an acknowledgement waits for a check in flight: read once, no notice after it is seen") {
            runTest {
                val gate = CompletableDeferred<Unit>()
                val start = FakeStart(removed(), readGate = gate)
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope)
                val both = List(2) { async { notices.startCheck() } }
                runCurrent() // the first check waits in its read, the second for it
                gate.complete(Unit)
                both.awaitAll() shouldBe List(2) { HouseholdNotice.Removed("Home") }
                start.calls shouldBe READ_TWICE

                val again = FakeStart(removed(), readGate = CompletableDeferred())
                val seen = SelfHealNotices(again, FakeNames(), backgroundScope)
                val collection = async { seen.startCheck() }
                runCurrent()
                val acknowledgement = async { seen.acknowledge(HouseholdNotice.Removed("Home")) } // during the read
                runCurrent()
                again.readGate?.complete(Unit)
                collection.await() shouldBe HouseholdNotice.Removed("Home")
                acknowledgement.await()
                seen.startCheck() shouldBe null
                again.calls shouldBe READ_TWICE + listOf("read $ME", "unshare $ME $HOME", "clear $ME")
            }
        }

        test(
            "signed out reads nothing; a notice is only the signed-in user's; forget drops it and the copy unwritten",
        ) {
            runTest {
                val start = FakeStart(removed(), uid = null)
                val names = FakeNames()
                val notices = SelfHealNotices(start, names, backgroundScope)
                notices.startCheck() shouldBe null
                start.uid = ME
                notices.startCheck() shouldBe HouseholdNotice.Removed("Home")
                start.uid = "other" // another user's self-heal replaces it (with a household: #542 keeps the copy)
                start.facts = HouseholdFacts.InHousehold("away", true, HouseholdDoc.Live("owner"))
                notices.startCheck() shouldBe null
                start.uid = ME
                start.facts = removed()
                notices.startCheck() shouldBe HouseholdNotice.Removed("Home") // read again
                notices.forget() shouldBe true // the sign-out (M1-186)
                start.facts = HouseholdFacts.NoHousehold
                notices.startCheck() shouldBe null
                start.calls shouldBe READ_TWICE + "read other" + READ_TWICE + "read $ME" // none signed out
                names.saved shouldBe null
            }
        }
    })

private fun member(ownerUid: String = "owner") = HouseholdFacts.InHousehold(HOME, true, HouseholdDoc.Live(ownerUid))

private const val PAST_INTERVAL = SelfHealNotices.RECHECK_INTERVAL_MS

/** A self-heal whose start's check found a live member, the app still in memory, and the interval over. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun TestScope.running(
    start: FakeStart,
    names: FakeNames = FakeNames(),
): SelfHealNotices {
    val notices = SelfHealNotices(start, names, backgroundScope, now = { testScheduler.currentTime })
    notices.startCheck()
    runCurrent() // an owner's marker delete
    start.calls.clear()
    testScheduler.advanceTimeBy(PAST_INTERVAL)
    return notices
}

// trace: M2-117 HH-06.7 HH-06.8

/** M2-117 (review D-01): the check again while the app stays in memory. */
@OptIn(ExperimentalCoroutinesApi::class)
class SelfHealRecheckTest :
    FunSpec({
        test("removed or deleted while running: the recheck raises the notice; only its acknowledgement writes") {
            runTest {
                val gone =
                    mapOf(
                        removed() to HouseholdNotice.Removed("Home"),
                        tombstone(ownMemberDoc = true) to HouseholdNotice.HouseholdDeleted("Home"),
                    )
                for ((facts, notice) in gone) {
                    val start = FakeStart(member())
                    val names = FakeNames()
                    val notices = running(start, names)
                    val shown = mutableListOf<HouseholdNotice?>()
                    backgroundScope.launch { notices.pending().collect { shown += it } }
                    runCurrent()
                    start.facts = facts
                    notices.recheck()
                    runCurrent()
                    shown shouldBe listOf(null, notice) // the running start's collection gets it
                    start.calls shouldBe listOf("read $ME", "read $ME") // read twice, nothing written
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                    start.calls.clear()
                    notices.acknowledge()
                    start.calls.take(2) shouldBe listOf("read $ME", "unshare $ME $HOME")
                    start.calls.last() shouldBe "clear $ME"
                    start.facts shouldBe HouseholdFacts.NoHousehold
                    names.saved shouldBe null
                }
            }
        }

        test("a recheck writes nothing but the end of the user's own deletion, and raises exactly the step's notice") {
            checkAll(uids, anyFacts, copies, Arb.boolean()) { uid, facts, copy, refused ->
                runTest {
                    val start = FakeStart(member(), uid = uid)
                    val names = FakeNames(copy)
                    val notices = running(start, names)
                    start.facts = facts
                    notices.recheck(householdRefused = refused)
                    runCurrent()
                    val step = selfHealStep(uid, facts, copy)
                    val ends = step.cleanUpIn != null && !refused
                    start.calls.all { it == "read $uid" } shouldBe !ends
                    names.saved shouldBe copy.takeIf { !ends }
                    notices.pending().first() shouldBe step.notice
                }
            }
        }

        // trace: M2-156.1.1
        test("back at the front, the tombstone's own owner's deletion ends as at the start, with no notice, once") {
            runTest {
                val start = FakeStart(member())
                val names = FakeNames()
                val notices = running(start, names)
                start.facts = tombstone(ownMemberDoc = false, ownerUid = ME)
                notices.recheck()
                start.calls shouldBe listOf("read $ME", "cleanup $ME $HOME", "unshare $ME $HOME", "clear $ME")
                names.saved shouldBe null
                notices.pending().first() shouldBe null
                start.calls.clear()
                notices.recheck() // answered: not again within the interval
                start.calls shouldBe emptyList()
            }
        }

        // trace: M2-156.1.1
        test("a refusal, which the running deletion causes too, leaves its end to the next return, at once") {
            for (lost in listOf(false, true)) { // the refusal's own read met the lost connection too, or not
                runTest {
                    val start = FakeStart(member())
                    val notices = running(start)
                    notices.recheck() // answered just now
                    start.calls.clear()
                    start.facts = tombstone(ownMemberDoc = true, ownerUid = ME)
                    if (lost) start.answers += null as HouseholdFacts?
                    notices.recheck(householdRefused = true)
                    start.calls shouldBe listOf("read $ME")
                    notices.recheck()
                    start.calls.last() shouldBe "clear $ME"
                    start.facts shouldBe HouseholdFacts.NoHousehold
                }
            }
        }

        // trace: M2-156.1.1
        test("an end of the deletion that fails or hangs at the front keeps the copy; the next return tries again") {
            runTest {
                for (failing in listOf("cleanup", "unshare", "clear")) {
                    val start = FakeStart(member(), hangs = setOf(failing))
                    val names = FakeNames()
                    val notices = running(start, names)
                    start.facts = tombstone(ownMemberDoc = false, ownerUid = ME)
                    val before = currentTime
                    notices.recheck()
                    currentTime - before shouldBe SelfHealNotices.TIMEOUT_MS
                    start.calls.last().substringBefore(' ') shouldBe failing
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                    start.hangs = emptySet()
                    start.clears = false // online again, and the clear is refused
                    notices.recheck()
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                    start.clears = true
                    notices.recheck()
                    names.saved shouldBe null
                    start.facts shouldBe HouseholdFacts.NoHousehold
                }
            }
        }

        test("offline, a timeout or a permission error with the membership intact raise and write nothing") {
            runTest {
                for ((facts, hangs) in listOf(
                    null to false,
                    removed(ownMemberDoc = true) to false,
                    removed() to true,
                )) {
                    val start = FakeStart(member())
                    val names = FakeNames()
                    val notices = running(start, names)
                    start.facts = facts
                    if (hangs) start.hangs = setOf("read")
                    val before = currentTime
                    notices.recheck()
                    currentTime - before shouldBe if (hangs) SelfHealNotices.TIMEOUT_MS else 0L
                    notices.pending().first() shouldBe null
                    start.calls shouldBe listOf("read $ME")
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                }
            }
        }

        test("a second read that disagrees or fails raises nothing: a change in flight, ours or another phone's") {
            runTest {
                val otherHousehold = removed().copy(householdId = "away")
                val live = listOf(HouseholdFacts.NoHousehold, member(), removed(ownMemberDoc = true))
                for (second in live + listOf(null, tombstone(ownMemberDoc = false), otherHousehold)) {
                    val start = FakeStart(member())
                    val notices = running(start, FakeNames(null)) // no name tells the two households apart
                    start.answers += removed()
                    start.answers += second
                    notices.recheck()
                    notices.pending().first() shouldBe null
                    start.calls shouldBe listOf("read $ME", "read $ME")
                    start.facts = removed()
                    testScheduler.advanceTimeBy(PAST_INTERVAL / 6) // out of the app and back: nothing was answered
                    notices.recheck()
                    notices.pending().first() shouldBe HouseholdNotice.Removed(null)
                }
            }
        }

        test("two reads of the same deletion raise it though the cleanup deleted the own member doc between them") {
            runTest {
                val start = FakeStart(member())
                val notices = running(start)
                start.answers += tombstone(ownMemberDoc = true)
                start.facts = tombstone(ownMemberDoc = false)
                notices.recheck(householdRefused = true)
                notices.pending().first() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                start.calls.clear()
                notices.acknowledge() // no delete of a member doc that is gone
                start.calls shouldBe listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME", "clear $ME")
            }
        }

        test("not again within the interval of an answered read, unless the household read was refused") {
            runTest {
                var clock = 10 * PAST_INTERVAL
                val start = FakeStart(member())
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope, now = { clock })
                notices.startCheck()
                clock += PAST_INTERVAL - 1
                notices.recheck()
                start.calls.size shouldBe 1
                notices.recheck(householdRefused = true)
                start.calls.size shouldBe 2
                clock += PAST_INTERVAL
                notices.recheck()
                start.calls.size shouldBe 3
                clock = 0 // a phone clock set back does not hold the check off
                notices.recheck()
                start.calls.size shouldBe 4
                clock += PAST_INTERVAL
                start.answers += null as HouseholdFacts? // offline: no server read to save
                notices.recheck()
                notices.recheck()
                start.calls.size shouldBe 6
            }
        }

        test("nothing is read before the start's own check, signed out, for another user or after a sign-out") {
            runTest {
                val start = FakeStart(null)
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope, now = { testScheduler.currentTime })
                notices.recheck()
                notices.recheck(householdRefused = true)
                start.calls shouldBe emptyList() // the start's own check comes first: nothing before the first frame
                notices.pending().first() // fails, offline
                testScheduler.advanceTimeBy(PAST_INTERVAL)
                notices.recheck() // to the front: left to the next collection of pending(), so it is not read twice
                for (uid in listOf(null, "other")) {
                    start.uid = uid
                    notices.recheck(householdRefused = true)
                }
                start.uid = ME
                start.facts = removed()
                start.calls.size shouldBe 1
                notices.recheck(householdRefused = true)
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                notices.forget()
                start.calls.clear()
                notices.recheck(householdRefused = true)
                start.calls shouldBe emptyList()
            }
        }

        test(
            "checks at once are one, unless a refusal comes once the other reads; the start's check is waited for",
        ) {
            runTest {
                val checks =
                    mapOf(
                        listOf(false, false) to 1,
                        listOf(false, true) to 2,
                        listOf(true, true) to 2,
                        listOf(true, true, true) to 2, // the two that wait came before the second read
                    )
                for ((refused, reads) in checks) {
                    val start = FakeStart(member())
                    val notices = running(start)
                    val gate = CompletableDeferred<Unit>()
                    start.readGate = gate
                    val all = refused.map { async { notices.recheck(householdRefused = it) } }
                    runCurrent()
                    gate.complete(Unit)
                    all.awaitAll()
                    start.calls.size shouldBe reads
                }
                val gate = CompletableDeferred<Unit>()
                val first = FakeStart(member(), readGate = gate)
                val starting =
                    SelfHealNotices(first, FakeNames(), backgroundScope, now = { testScheduler.currentTime })
                val collection = async { starting.pending().first() }
                runCurrent() // the start's check is in its read
                val recheck = async { starting.recheck() }
                runCurrent()
                gate.complete(Unit)
                awaitAll(collection, recheck)
                first.calls shouldBe listOf("read $ME")
            }
        }

        test("a removal after a running check has read is raised by a refusal that waited, also when a read fails") {
            runTest {
                val between = listOf(removed(ownMemberDoc = true)) // removed between the read's docs
                val disagree = listOf(removed(), member())
                for (failing in listOf(emptyList(), listOf(null), listOf(removed(), null), between, disagree)) {
                    val gate = CompletableDeferred<Unit>()
                    val start = FakeStart(member())
                    val notices = running(start)
                    start.readGate = gate
                    start.answers += listOf(member()) + failing // what the running check, then a refusal, has read
                    start.facts = removed()
                    val checks = List(3) { async { notices.recheck(householdRefused = true) } }
                    runCurrent() // the first is in its read, the others wait
                    gate.complete(Unit)
                    checks.awaitAll()
                    notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                    start.calls.size shouldBe 3 + failing.size
                }
            }
        }

        test("a notice not yet seen is not read again; writes that failed at OK are offered again, with no restart") {
            runTest {
                val start = FakeStart(member(), clears = false)
                val notices = running(start)
                start.facts = removed()
                notices.recheck()
                testScheduler.advanceTimeBy(PAST_INTERVAL)
                notices.recheck(householdRefused = true)
                start.calls.size shouldBe 2
                val acknowledgement = async { notices.acknowledge() } // offline: the clear fails
                val during = async { notices.recheck(householdRefused = true) }
                awaitAll(acknowledgement, during) // the recheck waited, so it saw the writes end
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                start.clears = true
                notices.acknowledge()
                notices.recheck(householdRefused = true)
                notices.pending().first() shouldBe null
                start.facts shouldBe HouseholdFacts.NoHousehold
            }
        }
    })

/** The server's states that raise a notice about [HOME]: removed, or another owner's tombstone. */
private val noticed =
    Arb.element(removed(), tombstone(ownMemberDoc = false), tombstone(ownMemberDoc = true))

// trace: M2-156 HH-06.1 HH-06.6 HH-06.7

/** M2-156 (#1240): a notice left open while the membership changed, on another phone or by the owner. */
@OptIn(ExperimentalCoroutinesApi::class)
class SelfHealStaleNoticeTest :
    FunSpec({
        test("two phones show the removal; OK and a rejoin on one: OK on the other writes nothing (#1240)") {
            runTest {
                for (whileRunning in listOf(false, true)) { // the tablet's notice came at a start, or at a recheck
                    val server = FakeStart(if (whileRunning) member() else removed())
                    val names = FakeNames()
                    val tablet = running(server, names)
                    server.facts = removed()
                    if (whileRunning) tablet.recheck()
                    tablet.startCheck() shouldBe HouseholdNotice.Removed("Home")
                    val phone = SelfHealNotices(server, FakeNames(), backgroundScope)
                    phone.startCheck() shouldBe HouseholdNotice.Removed("Home")
                    phone.acknowledge()
                    server.facts shouldBe HouseholdFacts.NoHousehold
                    server.facts = member() // a new invite, and the list shared again
                    server.calls.clear()
                    tablet.acknowledge()
                    server.calls shouldBe listOf("read $ME") // no unshare, no clear
                    server.facts shouldBe member()
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home") // the live household's copy stays
                    tablet.pending().first() shouldBe null // the dialog is gone
                }
            }
        }

        test("OK writes only while the server still gives the same notice of the same household; another is raised") {
            checkAll(noticed, anyFacts.orNull(), copies) { then, now, copy ->
                runTest {
                    val start = FakeStart(then)
                    val names = FakeNames(copy)
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    (notices.startCheck() != null) shouldBe true
                    start.facts = now
                    start.calls.clear()
                    notices.acknowledge()
                    val wasRemoved = then.household == HouseholdDoc.Refused
                    val same = (now as? HouseholdFacts.InHousehold)?.takeIf { it.householdId == HOME }
                    val gone = wasRemoved && same?.household == HouseholdDoc.Refused && !same.ownMemberDoc
                    val deleted = !wasRemoved && same?.household == HouseholdDoc.Tombstone("owner")
                    val invites = listOf("invites $ME $HOME").filter { deleted }
                    val p6 = listOf("delete $ME $HOME").filter { deleted && same.ownMemberDoc }
                    val writes = listOf("unshare $ME $HOME") + invites + p6 + "clear $ME"
                    val cleared = gone || deleted || now == HouseholdFacts.NoHousehold
                    // a tombstone is for good: a removal after it is the other phone's clear between the read's docs
                    val clearing = !wasRemoved && same?.household == HouseholdDoc.Refused
                    val other = now?.let { selfHealStep(ME, it, copy).notice }.takeIf { !cleared && !clearing }
                    val again = listOf("read $ME").filter { other != null } // another notice needs two reads
                    start.calls shouldBe listOf("read $ME") + again + if (gone || deleted) writes else emptyList()
                    // the copy goes exactly when householdId did, here or on another phone (HH-06 name)
                    names.saved shouldBe copy.takeIf { !cleared }
                    notices.pending().first() shouldBe other
                    notices.acknowledge() // the raised one is of its own household: its OK clears, nothing comes back
                    if (other != null) start.calls.last() shouldBe "clear $ME"
                }
            }
        }

        test("a removal's OK after a rejoin and the household's deletion raises HH-06, whose OK cleans up (HH-06.7)") {
            runTest {
                val start = FakeStart(removed())
                val names = FakeNames()
                val notices = SelfHealNotices(start, names, backgroundScope)
                notices.startCheck() shouldBe HouseholdNotice.Removed("Home")
                start.facts = tombstone(ownMemberDoc = true) // rejoined on the phone, then the owner deleted it
                start.calls.clear()
                notices.acknowledge()
                start.calls shouldBe listOf("read $ME", "read $ME") // no write before the user saw the deletion
                notices.pending().first() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                notices.acknowledge()
                start.calls.drop(2) shouldBe
                    listOf("read $ME", "unshare $ME $HOME", "invites $ME $HOME", "delete $ME $HOME", "clear $ME")
                names.saved shouldBe null
                notices.pending().first() shouldBe null
            }
        }

        test("another notice at OK needs a second read that gives it too: a change can be in between") {
            runTest {
                val away = removed().copy(householdId = "away")
                for (second in listOf(HouseholdFacts.NoHousehold, member(), removed(), null)) {
                    val start = FakeStart(member())
                    val notices = running(start, FakeNames(null)) // no name tells the two households apart
                    start.facts = tombstone(ownMemberDoc = false)
                    notices.recheck()
                    notices.pending().first() shouldBe HouseholdNotice.HouseholdDeleted(null)
                    start.calls.clear()
                    start.answers += away // joined and left on the other phone, the leave after this read's users doc
                    start.answers += second
                    notices.acknowledge()
                    start.calls shouldBe listOf("read $ME", "read $ME")
                    notices.pending().first() shouldBe null
                    testScheduler.advanceTimeBy(PAST_INTERVAL)
                    notices.recheck() // still deleted after all: offered again
                    notices.pending().first() shouldBe HouseholdNotice.HouseholdDeleted(null)
                }
            }
        }

        test("a second OK on the old notice, during its check or after it, does not end the notice the check raised") {
            runTest {
                val gate = CompletableDeferred<Unit>()
                val start = FakeStart(removed())
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope)
                val old = checkNotNull(notices.startCheck())
                start.facts = tombstone(ownMemberDoc = true)
                start.calls.clear()
                start.readGate = gate
                val taps = List(2) { async { notices.acknowledge(old) } }
                runCurrent() // the first is in its read, the second waits for it
                gate.complete(Unit)
                taps.awaitAll()
                notices.acknowledge(old) // the old dialog is still fading out
                notices.pending().first() shouldBe HouseholdNotice.HouseholdDeleted("Home")
                start.calls shouldBe listOf("read $ME", "read $ME") // nothing written
            }
        }

        test("a check at OK that fails or hangs writes nothing and keeps the copy; the cleanup is offered again") {
            runTest {
                for (hangs in listOf(false, true)) {
                    for (offeredBy in listOf("the front", "a refusal", "a start")) {
                        val start = FakeStart(member())
                        val names = FakeNames()
                        val notices = running(start, names)
                        start.facts = removed()
                        notices.recheck()
                        notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                        start.calls.clear()
                        if (hangs) start.hangs = setOf("read") else start.answers += null as HouseholdFacts?
                        val before = currentTime
                        notices.acknowledge()
                        currentTime - before shouldBe if (hangs) SelfHealNotices.TIMEOUT_MS else 0L
                        start.calls shouldBe listOf("read $ME")
                        names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                        notices.pending().first() shouldBe null // seen
                        start.hangs = emptySet() // online again
                        testScheduler.advanceTimeBy(PAST_INTERVAL)
                        val next =
                            if (offeredBy == "a start") SelfHealNotices(start, names, backgroundScope) else notices
                        if (offeredBy != "a start") next.recheck(householdRefused = offeredBy == "a refusal")
                        next.startCheck() shouldBe HouseholdNotice.Removed("Home")
                        next.acknowledge()
                        start.calls.takeLast(2) shouldBe listOf("unshare $ME $HOME", "clear $ME")
                        start.facts shouldBe HouseholdFacts.NoHousehold
                        names.saved shouldBe null
                    }
                }
            }
        }
    })

// trace: M2-46 HH-06.10

/** M2-46 (#713 fix 2b): the start's check runs behind the first value, in the application's scope. */
@OptIn(ExperimentalCoroutinesApi::class)
class SelfHealOffTheFirstFrameTest :
    FunSpec({
        test("the first value comes at once while the reads never answer; the notice comes when they do") {
            runTest {
                val deleted = HouseholdNotice.HouseholdDeleted("Home")
                for (notice in listOf(HouseholdNotice.Removed("Home"), deleted)) {
                    val gate = CompletableDeferred<Unit>()
                    val facts = if (notice == deleted) tombstone(ownMemberDoc = true) else removed()
                    val start = FakeStart(facts, readGate = gate)
                    val names = FakeNames()
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    val shown = mutableListOf<HouseholdNotice?>()
                    val before = currentTime
                    backgroundScope.launch { notices.pending().collect { shown += it } }
                    runCurrent()
                    shown shouldBe listOf(null)
                    currentTime shouldBe before
                    gate.complete(Unit)
                    runCurrent()
                    shown shouldBe listOf(null, notice)
                    start.calls.all { it == "read $ME" } shouldBe true // nothing written before the user saw it
                    notices.acknowledge()
                    start.facts shouldBe HouseholdFacts.NoHousehold // cleared
                    names.saved shouldBe null
                    runCurrent()
                    shown shouldBe listOf(null, notice, null)
                }
            }
        }

        test("the check outlives the collection that began it: the tombstone owner's cleanup ends") {
            runTest {
                val gate = CompletableDeferred<Unit>()
                val start = FakeStart(tombstone(ownMemberDoc = true, ownerUid = ME), readGate = gate)
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope)
                notices.pending().first() shouldBe null // the collection ends with its first value
                runCurrent()
                gate.complete(Unit)
                runCurrent()
                start.calls shouldBe listOf("read $ME", "cleanup $ME $HOME", "unshare $ME $HOME", "clear $ME")
            }
        }

        test("a new collection does not wait for a recheck's reads (R1-03 of #1227)") {
            runTest {
                val start = FakeStart(member())
                val notices = running(start)
                start.hangs = setOf("read")
                backgroundScope.launch { notices.recheck() }
                runCurrent()
                val before = currentTime
                notices.pending().first() shouldBe null
                currentTime shouldBe before
            }
        }

        test("one check at a time: a new collection takes over from a check still running") {
            runTest {
                val start = FakeStart(removed(), hangs = setOf("read"))
                val notices = SelfHealNotices(start, FakeNames(), backgroundScope)
                repeat(3) {
                    notices.pending().first() shouldBe null
                    runCurrent()
                }
                start.calls.size shouldBe 3
                start.hangs = emptySet()
                notices.pending().first() shouldBe null
                runCurrent() // no wait for the hung ones
                notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                currentTime shouldBe 0L
            }
        }

        test("a sign-out ends a check still running or waiting, without its time limit; the next start reads again") {
            runTest {
                for (behindRecheck in listOf(false, true)) {
                    val start = FakeStart(null) // no check finished yet: every new one reads
                    val names = FakeNames()
                    val notices =
                        if (behindRecheck) running(start, names) else SelfHealNotices(start, names, backgroundScope)
                    start.facts = removed()
                    start.hangs = setOf("read")
                    if (behindRecheck) backgroundScope.launch { notices.recheck(householdRefused = true) }
                    runCurrent()
                    notices.pending().first() shouldBe null
                    runCurrent() // the check hangs in its read, or waits for the recheck that does
                    val before = currentTime
                    notices.forget() shouldBe true
                    currentTime - before shouldBe if (behindRecheck) SelfHealNotices.TIMEOUT_MS else 0L
                    names.saved shouldBe null
                    start.hangs = emptySet()
                    testScheduler.advanceTimeBy(PAST_INTERVAL)
                    start.calls shouldBe listOf("read $ME") // the ended check reads nothing more
                    notices.pending().first() shouldBe null // no notice left over
                    runCurrent()
                    notices.pending().first() shouldBe HouseholdNotice.Removed(null)
                }
            }
        }

        test("the home is in use meanwhile: a second read that disagrees or fails raises nothing, and writes nothing") {
            runTest {
                val otherHousehold = removed().copy(householdId = "away")
                val changed = listOf(HouseholdFacts.NoHousehold, member(), tombstone(ownMemberDoc = false))
                for (second in changed + listOf(null, otherHousehold)) {
                    val start = FakeStart(removed())
                    val names = FakeNames()
                    start.answers += removed() // this phone's own Leave between two docs of a read looks like this
                    start.answers += second
                    val notices = SelfHealNotices(start, names, backgroundScope)
                    notices.pending().first() shouldBe null
                    runCurrent()
                    notices.pending().first() shouldBe null
                    start.calls shouldBe listOf("read $ME", "read $ME")
                    names.saved shouldBe HouseholdNameCopy(HOME, "Home")
                    runCurrent() // the collection above asked again, and both reads agree
                    notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                }
            }
        }

        test("a name saved while the check read no household is a new household's, and stays (#542)") {
            runTest {
                val gate = CompletableDeferred<Unit>()
                val names = FakeNames()
                val start = FakeStart(HouseholdFacts.NoHousehold, readGate = gate)
                SelfHealNotices(start, names, backgroundScope).pending().first() shouldBe null
                runCurrent()
                names.saved = HouseholdNameCopy("away", "Away") // the user joined on the home
                gate.complete(Unit)
                runCurrent()
                names.saved shouldBe HouseholdNameCopy("away", "Away")
            }
        }
    })
