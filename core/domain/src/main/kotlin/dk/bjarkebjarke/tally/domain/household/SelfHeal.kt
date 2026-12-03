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
    return when {
        household == HouseholdDoc.Refused && !facts.ownMemberDoc -> {
            SelfHealStep(HouseholdNotice.Removed(name), clear = true)
        }

        household is HouseholdDoc.Tombstone && household.ownerUid != uid -> {
            SelfHealStep(HouseholdNotice.HouseholdDeleted(name), clear = !facts.ownMemberDoc)
        }

        else -> {
            SelfHealStep(null, clear = false)
        }
    }
}

/**
 * [HouseholdNotices] from the start-up self-heal (M1-102): the first collection for a signed-in user reads [start]
 * and does [selfHealStep]. A removal clears `householdId` first; only then does its notice take the copy's name and the
 * copy go (P8), so a failed clear raises nothing and keeps the copy. HH-06 is raised whether or not its clear ran or
 * worked; its copy goes at [acknowledge]. A notice stays until [acknowledge], across collections, and only for the
 * user it was raised for. A self-heal that failed or took longer than [timeoutMs] runs again at the next collection;
 * one that finished does not run again for that user in this process (the next start).
 */
class SelfHealNotices(
    private val start: HouseholdStart,
    private val names: HouseholdNameStore,
    private val timeoutMs: Long = TIMEOUT_MS,
) : HouseholdNotices {
    private class Held(
        val uid: String,
        val notice: HouseholdNotice,
    )

    private val lock = Mutex()
    private val held = MutableStateFlow<Held?>(null)
    private var healed: String? = null // guarded by lock

    override fun pending(): Flow<HouseholdNotice?> =
        flow {
            val uid = start.signedInUid()
            if (uid != null) {
                lock.withLock { if (healed != uid && withTimeoutOrNull(timeoutMs) { heal(uid) } == true) healed = uid }
            }
            emitAll(held.map { it?.takeIf { held -> held.uid == uid }?.notice })
        }

    override suspend fun acknowledge() {
        held.value = null
        names.delete()
    }

    /** True once [uid]'s self-heal has finished, false when it should run again. */
    private suspend fun heal(uid: String): Boolean {
        val facts = start.read(uid) ?: return false
        val step = selfHealStep(uid, facts, names.copy())
        val cleared = step.clear && start.clear(uid)
        val removal = step.notice is HouseholdNotice.Removed
        if (removal && cleared) names.delete()
        if (!removal || cleared) held.value = step.notice?.let { Held(uid, it) }
        return !step.clear || cleared
    }

    companion object {
        /** How long a start waits for the self-heal before it goes on without a notice. */
        const val TIMEOUT_MS = 5_000L
    }
}
