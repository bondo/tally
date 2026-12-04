package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The start-up self-heal's reads and its clear (PLAN 3.1 users/{uid}), from the server, for the user Firebase Auth has
 * signed in. An implementation throws nothing but `CancellationException`.
 */
interface HouseholdStart {
    /** The signed-in user's uid, or null while signed out. Asks no server. */
    fun signedInUid(): String?

    /** [uid]'s household as the server lets [uid] read it; null when [uid] is not signed in or a read failed. */
    suspend fun read(uid: String): HouseholdFacts?

    /** Sets [uid]'s `householdId` to null; false when [uid] is not signed in, the rules refused it or it failed. */
    suspend fun clear(uid: String): Boolean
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
    /** A live household the caller may read: a member's read. */
    data object Live : HouseholdDoc

    /** Deleted (the tombstone read, M1-08), by the household's owner [ownerUid]. */
    data class Tombstone(
        val ownerUid: String,
    ) : HouseholdDoc

    /** The rules refuse the read: a live household the caller is not a member of (removed), or none at all. */
    data object Refused : HouseholdDoc
}

/** What one self-heal does: the [notice] it raises, and whether it clears the stale `householdId`. */
data class SelfHealStep(
    val notice: HouseholdNotice?,
    val clear: Boolean,
)

/**
 * The self-heal of PLAN 3.1 users/{uid} for [uid] with these [facts] and the app's household-name [copy]. Removed (no
 * member doc, the read refused): the removal notice (P8), and the clear. Another owner's tombstone: HH-06, and the
 * clear once the own member doc is gone (the M1-08 rule; P6's delete before it is M1-31's). A notice carries the copy's
 * name only when the copy is of that household (HH-06 household name). Nothing for no household, a member of a live
 * one, reads that disagree (a change between the two; the next start sees it), and the tombstone's own owner, whose
 * start resumes the cleanup (M1-31).
 */
fun selfHealStep(
    uid: String,
    facts: HouseholdFacts,
    copy: HouseholdNameCopy?,
): SelfHealStep {
    if (facts !is HouseholdFacts.InHousehold) return SelfHealStep(null, clear = false)
    val name = copy?.takeIf { it.householdId == facts.householdId }?.name
    val household = facts.household
    val notice =
        when {
            household == HouseholdDoc.Refused && !facts.ownMemberDoc -> HouseholdNotice.Removed(name)
            household is HouseholdDoc.Tombstone && household.ownerUid != uid -> HouseholdNotice.HouseholdDeleted(name)
            else -> null
        }
    return SelfHealStep(notice, clear = notice != null && !facts.ownMemberDoc)
}

/**
 * [HouseholdNotices] from the start-up self-heal (M1-102): the first collection for a signed-in user reads [start]
 * and does [selfHealStep], whose notice takes the copy's name as it is then (P8). The notice comes first and the writes
 * at [acknowledge]: the clear, when the step has one, then the copy's deletion (PLAN 3.1 HH-06 household name). So a
 * process that ends before the user saw the notice leaves `householdId` and the copy for the next start, which raises
 * the same notice with the same name. A clear that fails or takes longer than [timeoutMs] keeps the copy too; the next
 * start tries again. The notice stays across collections until [acknowledge] or [forget], for the user it was raised
 * for. A read that failed or took longer than [timeoutMs] raises nothing and runs again at the next collection; once
 * a self-heal finished (no notice, or one acknowledged), it does not run again in this process for that user, unless a
 * self-heal for another user ran since.
 */
class SelfHealNotices(
    private val start: HouseholdStart,
    private val names: HouseholdNameStore,
    private val timeoutMs: Long = TIMEOUT_MS,
) : HouseholdNotices {
    private class Held(
        val uid: String,
        val notice: HouseholdNotice,
        val clear: Boolean,
    )

    private val lock = Mutex()
    private val held = MutableStateFlow<Held?>(null)

    private var healed: String? = null // the user whose self-heal finished; read and written under lock

    override fun pending(): Flow<HouseholdNotice?> =
        flow {
            val uid = start.signedInUid()
            if (uid != null) lock.withLock { heal(uid) }
            emitAll(held.map { it?.takeIf { held -> held.uid == uid }?.notice })
        }

    override suspend fun acknowledge() {
        lock.withLock {
            val seen = held.value
            if (seen != null) {
                held.value = null
                healed = seen.uid
                // A failed delete leaves the copy for the sign-out's (M1-186); its name fits no later notice.
                if (!seen.clear || withTimeoutOrNull(timeoutMs) { start.clear(seen.uid) } == true) names.delete()
            }
        }
    }

    /**
     * For the sign-out (M1-186): drops the notice without the clear, deletes the household-name copy, and lets the next
     * collection read again; false when the copy could not be deleted. It waits for a self-heal or an acknowledgement
     * still running (each bounded by [timeoutMs] on the server), so a copy their reads save goes too (R1-01).
     */
    suspend fun forget(): Boolean =
        lock.withLock {
            held.value = null
            healed = null
            names.delete()
        }

    private suspend fun heal(uid: String) {
        if (healed == uid || held.value?.uid == uid) return
        val facts = withTimeoutOrNull(timeoutMs) { start.read(uid) } ?: return
        val step = selfHealStep(uid, facts, names.copy())
        held.value = step.notice?.let { Held(uid, it, step.clear) }
        healed = if (step.notice == null) uid else null
    }

    companion object {
        /** How long a start waits for the self-heal's read, and an acknowledgement for its clear. */
        const val TIMEOUT_MS = 5_000L
    }
}
