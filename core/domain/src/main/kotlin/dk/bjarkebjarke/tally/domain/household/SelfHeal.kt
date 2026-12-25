package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The start-up self-heal's reads and its writes, the unshare of the own lists, P6's delete and the clear (PLAN 3.1
 * users/{uid}), the owner's delete of leftover removed markers (PLAN 3.1 Remove member) and the tombstone owner's
 * cleanup (Delete household), from the server, for the user Firebase Auth has signed in. An implementation throws
 * nothing but `CancellationException`.
 */
interface HouseholdStart {
    /** The signed-in user's uid, or null while signed out. Asks no server. */
    fun signedInUid(): String?

    /**
     * [uid]'s household as the server lets [uid] read it; null when [uid] is not signed in, a read failed, or
     * `users/{uid}` names another household by the end ([pastTheListener]).
     */
    suspend fun read(uid: String): HouseholdFacts?

    /** Sets [uid]'s `householdId` to null; false when [uid] is not signed in, the rules refused it or it failed. */
    suspend fun clear(uid: String): Boolean

    /**
     * Deletes [uid]'s own `members/{uid}` in [householdId] (P6 under a tombstone); false when [uid] is not signed in,
     * the rules refused it or it failed.
     */
    suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ): Boolean

    /**
     * Deletes every invite [uid] created for the tombstone [householdId], open or expired, listed from the server on
     * `householdId` and `createdBy` (the creator's leftovers rule, PLAN 3.1 Delete household), in pages of up to 10
     * (ADR 0002 (e)); false when [uid] is not signed in, the rules refused it or it failed (the pages already deleted
     * stay deleted, and a run again deletes the rest). Other members' invites stay.
     */
    suspend fun deleteOwnInvites(
        uid: String,
        householdId: String,
    ): Boolean

    /**
     * Deletes every `removed/{uid}` marker in [householdId], which [uid] owns (a Remove member that ended before its
     * marker delete, PLAN 3.1); false when [uid] is not signed in, the rules refused it or it failed.
     */
    suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ): Boolean

    /**
     * The cleanup of the tombstone [householdId], which [uid] owns (PLAN 3.1 Delete household): its invites, then its
     * removed markers, then its members, the own member doc included, deleted in pages; false when [uid] is not signed
     * in, the rules refused it or it failed (the pages already deleted stay deleted). Nothing here checks that it is a
     * tombstone (the rules would let a live household's owner delete its invites and markers), so a caller passes only
     * a household this start read as [uid]'s tombstone.
     */
    suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ): Boolean

    /**
     * Sets `sharedWith = null` on every list [uid] created that is shared with [householdId], listed from the server,
     * in pages (PLAN 3.1 users/{uid}, self-heal order), except one the server holds as being deleted, which stays
     * shared until its delete ends (M2-173.1); false when [uid] is not signed in, the rules refused it or it
     * failed (the pages already unshared stay unshared, and a run again unshares the rest).
     */
    suspend fun unshareOwnLists(
        uid: String,
        householdId: String,
    ): Boolean
}

/** The caller's `users/{uid}.householdId` and what the rules let them read under it (PLAN 3.1 Reads). */
sealed interface HouseholdFacts {
    data object NoHousehold : HouseholdFacts

    /** [householdId] is set; [ownMemberDoc] tells whether `members/{uid}` exists there (a get allowed anywhere). */
    data class InHousehold(
        val householdId: String,
        val ownMemberDoc: Boolean,
        val household: HouseholdDoc,
    ) : HouseholdFacts
}

/** The household doc the caller's `householdId` points at. */
sealed interface HouseholdDoc {
    /** A live household the caller may read (a member's read), owned by [ownerUid]. */
    data class Live(
        val ownerUid: String,
    ) : HouseholdDoc

    /** Deleted (the tombstone read, M1-08), by the household's owner [ownerUid]. */
    data class Tombstone(
        val ownerUid: String,
    ) : HouseholdDoc

    /** The rules refuse the read: a live household the caller is not a member of (removed), or none at all. */
    data object Refused : HouseholdDoc
}

/**
 * What one self-heal does: the [notice] it raises and, at its acknowledgement, the household whose own member doc it
 * deletes first ([deleteOwnMemberIn], P6), and whether it then clears the stale `householdId`. Without a notice, at
 * once: the live household whose leftover removed markers its owner deletes ([deleteMarkersIn], PLAN 3.1 Remove
 * member), or the tombstone whose owner resumes its cleanup ([cleanUpIn], PLAN 3.1 Delete household) and then clears.
 * Every clear first unshares the user's own lists shared with the stale household ([unshareIn], PLAN 3.1 self-heal
 * order): before P6's delete, and after the owner's cleanup.
 */
data class SelfHealStep(
    val notice: HouseholdNotice?,
    val deleteOwnMemberIn: String? = null,
    val clear: Boolean,
    val deleteMarkersIn: String? = null,
    val cleanUpIn: String? = null,
    val unshareIn: String? = null,
    /** Under another owner's tombstone: the household whose own invites are deleted before P6's delete (#281). */
    val deleteInvitesIn: String? = null,
)

/**
 * The self-heal of PLAN 3.1 users/{uid} for [uid] with these [facts] and the app's household-name [copy]. Removed (no
 * member doc, the read refused): the removal notice (P8), and the clear. Another owner's tombstone: HH-06, the delete
 * of the own member doc while it is there (P6), and then the clear, which the M1-08 rule allows only once that doc is
 * gone. Every clear unshares the user's own lists shared with the stale household first, before P6's delete too (PLAN
 * 3.1 users/{uid}, self-heal order). A notice carries the copy's name only when the copy is of that household (HH-06
 * household name). No notice for no household, a member of a live one, reads that disagree (a change between the two;
 * the next check sees it), and the tombstone's own owner, whose start resumes the cleanup, then unshares and clears
 * (PLAN 3.1 Delete household). The live household's owner deletes the removed markers a Remove member left (PLAN 3.1
 * Remove member; M2-23 unshares the removed member's lists before each delete).
 */
fun selfHealStep(
    uid: String,
    facts: HouseholdFacts,
    copy: HouseholdNameCopy?,
): SelfHealStep {
    if (facts !is HouseholdFacts.InHousehold) return SelfHealStep(notice = null, clear = false)
    val name = copy?.takeIf { it.householdId == facts.householdId }?.name
    val household = facts.household
    val notice =
        when {
            household == HouseholdDoc.Refused && !facts.ownMemberDoc -> HouseholdNotice.Removed(name)
            household is HouseholdDoc.Tombstone && household.ownerUid != uid -> HouseholdNotice.HouseholdDeleted(name)
            else -> null
        }
    val othersTombstone = notice is HouseholdNotice.HouseholdDeleted
    val p6 = othersTombstone && facts.ownMemberDoc
    val owner = household is HouseholdDoc.Live && household.ownerUid == uid
    val cleanUp = household is HouseholdDoc.Tombstone && household.ownerUid == uid
    val clear = notice != null || cleanUp
    return SelfHealStep(
        notice,
        deleteOwnMemberIn = facts.householdId.takeIf { p6 },
        clear = clear,
        deleteMarkersIn = facts.householdId.takeIf { owner },
        cleanUpIn = facts.householdId.takeIf { cleanUp },
        unshareIn = facts.householdId.takeIf { clear },
        deleteInvitesIn = facts.householdId.takeIf { othersTombstone }, // member doc or not: the rules need none (#281)
    )
}

/** False when the member doc is there but the household refused: a removal between the two reads, not an answer. */
private fun settled(facts: HouseholdFacts) =
    facts !is HouseholdFacts.InHousehold || !facts.ownMemberDoc || facts.household != HouseholdDoc.Refused

/** The writes of an acknowledged [step] in order (unshare, own invites, P6's delete, clear); a failed one ends them. */
private suspend fun HouseholdStart.write(
    uid: String,
    step: SelfHealStep,
): Boolean {
    val shared = step.unshareIn
    val invites = step.deleteInvitesIn
    val household = step.deleteOwnMemberIn
    return (shared == null || unshareOwnLists(uid, shared)) &&
        (invites == null || deleteOwnInvites(uid, invites)) &&
        (household == null || deleteOwnMember(uid, household)) &&
        (!step.clear || clear(uid))
}

/** Whether two reads' steps give the same notice, or none, of the same household. */
private fun SelfHealStep.agrees(other: SelfHealStep) = notice == other.notice && unshareIn == other.unshareIn

/** The checks run so far, for [SelfHealNotices.recheck]. */
private class Checked {
    var uid: String? = null // the user whose start's own check ran

    /**
     * The clock when the last check ended with an answer, a notice's two reads agreeing; null when a refusal came since
     * and got none, or a recheck left the end of the user's own deletion to the next return to the front.
     */
    var answeredAt: Long? = null
    var refusals = 0 // the last refused recheck that a recheck's reads begun after it have answered

    /** Not true of a clock set back. */
    fun lately(now: Long) = answeredAt?.let { now - it in 0..<SelfHealNotices.RECHECK_INTERVAL_MS } == true
}

/**
 * [HouseholdNotices] from the start-up self-heal (M1-102): the first collection for a signed-in user begins the start's
 * own check ([startCheck]) in [scope], the application's, and gets its first value at once, so the start waits for no
 * read (#713, M2-46). The check reads [start] and
 * does [selfHealStep], whose notice takes the copy's name as it is then (P8). The notice comes first and the writes at
 * [acknowledge], by a new read and only while the notice still holds (#1240): the unshare of the own lists, the delete
 * of the own invites of the tombstone (#281), then P6's delete of the own member doc, when the step has one, then the
 * clear, then the copy's deletion (PLAN 3.1 self-heal order, HH-06 household name). So a process that ends before the
 * user saw the notice, or between two writes, leaves `householdId` and the copy for the next start, which raises the
 * same notice with the same name. A write that fails, or the writes together taking longer than [timeoutMs], keeps the
 * copy too (a failed write skips the ones after it: no clear while a list but one being deleted stays shared, and none
 * the rules would refuse before P6); the next start tries again. The notice stays across collections until
 * [acknowledge] or [forget], for the user it was raised for. A start's read that failed or ran over [timeoutMs] raises
 * nothing and runs again at the next collection; a finished one (no notice, or one acknowledged) is not run again for
 * that user by a collection ([recheck], review D-01, looks again) unless another user's ran since. The delete of
 * the owner's leftover removed markers (each removed member's lists unshared first, M2-23) runs in [scope] after the
 * check (#574), within [timeoutMs]; one that failed or ran over runs again at the next
 * collection. The tombstone owner's cleanup runs within the check, then the unshare, the
 * clear and the copy's deletion, with no notice: one that failed or took longer keeps `householdId` and the copy, and
 * the next collection resumes it, and so does the next [recheck] at the front, for a deletion that lost the connection
 * while the app runs (M2-156.1.1). A self-heal that reads no household deletes the copy (#542): a clear the server
 * applied after [timeoutMs] kept it, as no write here can know it landed.
 */
class SelfHealNotices(
    private val start: HouseholdStart,
    private val names: HouseholdNameStore,
    private val scope: CoroutineScope,
    private val timeoutMs: Long = TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) : HouseholdNotices {
    private class Held(
        val uid: String,
        val notice: HouseholdNotice,
        val householdId: String?, // the notice's; no step, as its OK writes by a read of its own (#1240)
    )

    private val lock = Mutex()
    private val holding = MutableStateFlow<Held?>(null)

    override val held: Flow<HouseholdNotice?> =
        flow {
            val uid = start.signedInUid()
            emitAll(holding.map { it?.takeIf { held -> held.uid == uid }?.notice })
        }

    private var healed: String? = null // the user whose self-heal finished; read and written under lock
    private val checking = AtomicReference<Job?>() // the last start's check a collection began
    private var markerJob: Job? = null // the owner's running marker delete; read and written under lock
    private val checked = Checked() // read and written under lock
    private val refused = AtomicInteger() // the refused rechecks so far, counted as they come, before the lock

    override fun pending(): Flow<HouseholdNotice?> =
        flow {
            val uid = start.signedInUid()
            // one at a time: a check still running, offline say, ends for the new one, which does what it had left
            checking.getAndSet(scope.launch { startCheck() })?.cancel()
            emitAll(holding.map { it?.takeIf { held -> held.uid == uid }?.notice })
        }

    /** The start's own check, once per process and user when it finishes; the notice pending after it, if any. */
    suspend fun startCheck(): HouseholdNotice? {
        val uid = start.signedInUid() ?: return null
        return lock.withLock {
            if (healed != uid && holding.value?.uid != uid) heal(uid)
            holding.value?.takeIf { it.uid == uid }?.notice
        }
    }

    /**
     * Never before the start's own check. To the front also only once that check finished (a failed one is
     * [pending]'s to run again) and not lately: a read costs up to four server reads. A notice needs two reads that
     * both give it, as a change between a read's docs, a rejoin of the same household say, can look like a removal,
     * and its OK unshares lists first. Under the user's own tombstone it ends their deletion as the start does
     * ([cleanedUp]), to the front only: a refusal can come from that deletion, still running.
     */
    override suspend fun recheck(householdRefused: Boolean) {
        val uid = start.signedInUid() ?: return
        val refusal = if (householdRefused) refused.incrementAndGet() else 0
        lock.withLock {
            val due =
                if (householdRefused) {
                    checked.uid == uid && checked.refusals < refusal // not answered while this one waited
                } else {
                    healed == uid && !checked.lately(now())
                }
            if (!due || holding.value?.uid == uid) return@withLock
            // a refusal says that the last answer is old: when its own reads fail, the next return asks again at once
            checked.answeredAt = checked.answeredAt.takeIf { !householdRefused }
            val before = refused.get() // a refusal from here on can be of a change these reads miss
            val facts = read(uid)?.takeIf(::settled) ?: return@withLock // a failed read, the second too, is no answer
            val copy = names.copy()
            val step = selfHealStep(uid, facts, copy)
            val again = if (step.notice == null) step else selfHealStep(uid, read(uid) ?: return@withLock, copy)
            // a waiting refusal or the next return to the front asks again (S2-01)
            if (!again.agrees(step)) return@withLock
            checked.refusals = before
            checked.answeredAt = now().takeIf { cleanedUp(uid, again, mayWrite = !householdRefused) }
            if (again.notice != null) holding.value = Held(uid, again.notice, again.unshareIn)
        }
    }

    /** [uid]'s facts within [timeoutMs]; null when the read failed or took longer. */
    private suspend fun read(uid: String): HouseholdFacts? = withTimeoutOrNull(timeoutMs) { start.read(uid) }

    override suspend fun acknowledge(notice: HouseholdNotice) {
        lock.withLock {
            val seen = holding.value?.takeIf { it.notice == notice } ?: return@withLock // another one is not seen yet
            holding.value = null
            healed = seen.uid
            // A failed read or write keeps householdId and the copy for the next check's notice. A failed copy delete
            // (names.delete) leaves the copy for the sign-out's (M1-186); its name fits no later notice.
            if (cleared(seen)) names.delete()
        }
    }

    /**
     * Whether the user has no household after the OK on [seen], by one more read: the notice can be older than a
     * rejoin on another device (#1240). That read's writes run only while it gives the same notice of the same
     * household. Another notice is raised instead (HH-06.7), and its own OK writes, if a second read gives it too: as
     * at [recheck], a change between a read's docs can look like a removal. A member again keeps everything.
     * Without a household the other device's OK has done the writes.
     */
    private suspend fun cleared(seen: Held): Boolean {
        val facts = read(seen.uid) ?: return false
        val copy = names.copy()
        val step = selfHealStep(seen.uid, facts, copy)
        val notice = step.notice
        val same = notice != null && notice::class == seen.notice::class && step.unshareIn == seen.householdId
        // After a deletion (for good) it is the other device's clear: a second guard, as [HouseholdStart.read] confirms
        // a removal past an open listener (M2-299).
        val clearing = notice is HouseholdNotice.Removed && step.unshareIn == seen.householdId
        if (notice != null && !same && !clearing) {
            val again = read(seen.uid)?.let { selfHealStep(seen.uid, it, copy) }
            val confirmed = again?.notice == notice && again.unshareIn == step.unshareIn
            if (confirmed) holding.value = Held(seen.uid, notice, step.unshareIn)
        }
        return facts == HouseholdFacts.NoHousehold || (same && bounded { start.write(seen.uid, step) })
    }

    /**
     * For the sign-out (M1-186): drops the notice without the clear, deletes the household-name copy, and lets the next
     * collection read again; false when the copy could not be deleted. It cancels a start's check and a marker delete
     * still running (the home is in use while they run, M2-46) and waits for that check's end, a recheck or an
     * acknowledgement (each read bounded by [timeoutMs] on the server, as are the writes of either after its reads),
     * so a copy their reads save goes too (R1-01).
     */
    suspend fun forget(): Boolean {
        checking.getAndSet(null)?.cancel()
        return lock.withLock {
            markerJob?.cancel() // the next start deletes the markers
            markerJob = null
            holding.value = null
            healed = null
            checked.uid = null
            names.delete()
        }
    }

    /**
     * The home is in use while this reads (M2-46), so, as at [recheck], a notice needs a second read that gives it too:
     * a rejoin of the same household between a read's docs can look like a removal. Reads that disagree raise nothing
     * and run again at the next collection.
     */
    private suspend fun heal(uid: String) {
        checked.uid = uid
        val before = names.copy()
        val facts = read(uid) ?: return
        val copy = names.copy()
        // #542: a clear whose answer came after the time limit left the copy, and nothing else ends it. A copy saved
        // since the read began is of a household joined meanwhile.
        if (facts == HouseholdFacts.NoHousehold && copy != null && copy == before) names.delete()
        val first = selfHealStep(uid, facts, copy)
        val step = if (first.notice == null) first else read(uid)?.let { selfHealStep(uid, it, copy) }
        if (step?.agrees(first) != true) return
        checked.answeredAt = now()
        holding.value = step.notice?.let { Held(uid, it, step.unshareIn) }
        // the owner's deletion, resumed at once; a live household's markers go after the check
        healed = if (step.notice == null && cleanedUp(uid, step)) uid else null
        val markers = step.deleteMarkersIn
        if (markers != null) markerJob = scope.launch { deleteMarkers(uid, markers) } // not under the lock
    }

    /**
     * The owner's delete of the leftover removed markers in [householdId] (each removed member's lists unshared first
     * by [start]), within [timeoutMs], not under the lock, so a sign-out or an OK does not wait for it; one that
     * failed or took longer lets the next collection run it again, unless a sign-out or another user's self-heal ran
     * since. A sign-out cancels it ([forget]).
     */
    private suspend fun deleteMarkers(
        uid: String,
        householdId: String,
    ) {
        if (bounded { start.deleteRemovedMarkers(uid, householdId) }) return
        lock.withLock { if (healed == uid) healed = null }
    }

    /**
     * The cleanup of the [step]'s own tombstone, then its unshare and clear, all within one [timeoutMs]; then the
     * copy's deletion. True when that is done or the step has no such tombstone; false when it failed, took longer or
     * has yet to be done, as this caller may not write ([mayWrite]).
     */
    private suspend fun cleanedUp(
        uid: String,
        step: SelfHealStep,
        mayWrite: Boolean = true,
    ): Boolean {
        val tombstone = step.cleanUpIn ?: return true
        val shared = step.unshareIn
        val done =
            bounded {
                mayWrite &&
                    start.cleanUpDeleted(uid, tombstone) &&
                    (shared == null || start.unshareOwnLists(uid, shared)) &&
                    (!step.clear || start.clear(uid))
            }
        if (done && step.clear) names.delete() // a failed copy delete leaves the copy for the sign-out's (M1-186)
        return done
    }

    /** [write] within [timeoutMs]; false when it failed or took longer. */
    private suspend fun bounded(write: suspend () -> Boolean) = withTimeoutOrNull(timeoutMs) { write() } == true

    companion object {
        /**
         * How long the start's check or a recheck waits for each read and again for the owner's cleanup, unshare and
         * clear (the start's also for the marker delete), and an acknowledgement for its read and again for its writes.
         */
        const val TIMEOUT_MS = 5_000L

        /** The least time between two [recheck]s the app coming to the front asks for. */
        const val RECHECK_INTERVAL_MS = 60_000L
    }
}
