package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult.Failed
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.SelfHealStep
import dk.bjarkebjarke.tally.domain.household.WRITE_ATTEMPTS
import dk.bjarkebjarke.tally.domain.household.selfHealStep
import dk.bjarkebjarke.tally.domain.session.SignOut

/**
 * How a run of [DeleteAccount] ended: its [result], and whether it [wrote], that is sent a write, so the server may
 * have changed even when the write was refused or failed. A run that wrote nothing changed nothing (M1-32.4's marker).
 */
data class DeleteAccountRun(
    val result: DeleteAccountResult,
    val wrote: Boolean,
)

/** What "Delete account" shows first (AUTH-04): the confirm (wireframe 19) or transfer first (wireframe 38). */
enum class DeleteAccountCheck { Confirm, TransferFirst, NeedsConnection, Failed }

/**
 * "Delete account" (AUTH-04) in the order of PLAN 3.1 Account deletion: the recent sign-in ([Reauthentication]), then
 * the household step until the server says the caller has no household (a plain member leaves; the last member deletes
 * the household, its cleanup and the clear of `householdId` included; a tombstone or a removal an earlier run left is
 * settled as the start-up self-heal settles it, [selfHealStep]); then `users/{uid}`, then the Auth user, then the
 * sign-out steps 2-6 ([SignOut.discardingUnsentChanges]). The household steps read the server first and the last two
 * are safe to repeat, so a run that stopped anywhere (a crash, a failed write) goes on from there when run again (P7).
 * Offline nothing is asked and nothing written (SYNC-03). An owner with other members transfers first (wireframe 38),
 * with nothing written unless another member made the caller owner during their leave; the membership of one who joins
 * between the read and the Delete household is deleted with it, as in Delete household. M2 adds the list steps: the
 * anonymising before the leave, the own lists after it.
 */
class DeleteAccount(
    private val connectivity: Connectivity,
    private val start: HouseholdStart,
    private val households: Households,
    private val deletion: AccountDeletion,
    private val reauthentication: Reauthentication,
    private val signOut: SignOut,
) {
    /** Before the confirm (wireframe 19): an owner with other members transfers first (wireframe 38). */
    suspend fun check(): DeleteAccountCheck {
        if (!connectivity.isOnline()) return DeleteAccountCheck.NeedsConnection
        val uid = start.signedInUid()
        val facts = uid?.let { start.read(it) }
        return when (if (uid == null || facts == null) null else othersStay(uid, facts)) {
            false -> DeleteAccountCheck.Confirm
            true -> DeleteAccountCheck.TransferFirst
            null -> DeleteAccountCheck.Failed
        }
    }

    /** True when [uid] owns the live household in [facts] and another member stays; null when that read failed. */
    private suspend fun othersStay(
        uid: String,
        facts: HouseholdFacts,
    ): Boolean? =
        if (facts is HouseholdFacts.InHousehold && facts.household == HouseholdDoc.Live(uid)) {
            deletion.hasOtherMembers(uid, facts.householdId)
        } else {
            false
        }

    /** The deletion after [signIn]; also the way to go on after a run that ended in anything but Deleted. */
    suspend operator fun invoke(signIn: RecentSignIn): DeleteAccountRun {
        val uid = start.signedInUid()
        val before =
            when {
                !connectivity.isOnline() -> DeleteAccountResult.NeedsConnection
                uid == null -> Failed
                else -> reauthentication.signIn(signIn)
            }
        if (before != null || uid == null) return DeleteAccountRun(before ?: Failed, wrote = false)
        val run = Run(uid)
        val result = run.leftHousehold() ?: run.gone()
        return DeleteAccountRun(result, run.wrote)
    }

    /** One run's steps after the recent sign-in, for [uid]; [wrote] once it sent a write. */
    private inner class Run(
        private val uid: String,
    ) {
        var wrote = false
            private set

        private suspend fun <T> write(call: suspend () -> T): T {
            wrote = true
            return call()
        }

        /** Null once the server says [uid] has no household; otherwise how the deletion ends, after [tries] steps. */
        suspend fun leftHousehold(tries: Int = WRITE_ATTEMPTS): DeleteAccountResult? =
            when (val facts = start.read(uid)) {
                null -> Failed
                HouseholdFacts.NoHousehold -> null
                is HouseholdFacts.InHousehold -> step(facts) ?: if (tries > 1) leftHousehold(tries - 1) else Failed
            }

        /** `users/{uid}`, then the Auth user, then the sign-out steps 2-6; with no household left. */
        suspend fun gone(): DeleteAccountResult =
            if (!write { deletion.deleteUserDoc(uid) }) {
                Failed
            } else {
                when (write { deletion.deleteAuthUser() }) {
                    // Firebase signed out with the Auth user; SignedOutCleanup retries a failed clear (only the clear).
                    DeletionAnswer.Done -> DeleteAccountResult.Deleted.also { signOut.discardingUnsentChanges(true) }

                    DeletionAnswer.RecentSignInRequired -> DeleteAccountResult.SignInAgain

                    DeletionAnswer.NoConnection -> DeleteAccountResult.NeedsConnection

                    else -> Failed
                }
            }

        /** One step out of the household in [facts]: null to read again, or how the deletion ends. */
        private suspend fun step(facts: HouseholdFacts.InHousehold): DeleteAccountResult? {
            val id = facts.householdId
            val live = facts.household as? HouseholdDoc.Live
            return when {
                live == null -> Failed.takeUnless { settled(selfHealStep(uid, facts, copy = null)) }
                live.ownerUid != uid -> Failed.takeIf { write { households.leave(id) } == Leaving.Failed }
                else -> owned(id)
            }
        }

        /** [uid] owns the live household [id]: the last member deletes it; one with other members transfers first. */
        private suspend fun owned(id: String): DeleteAccountResult? =
            when (deletion.hasOtherMembers(uid, id)) {
                false -> Failed.takeIf { write { households.deleteHousehold(id) } == Deletion.Failed }
                true -> DeleteAccountResult.TransferFirst
                null -> Failed
            }

        /** A tombstone's or a removal's writes as the self-heal's; none when the reads disagree (a removal between). */
        private suspend fun settled(step: SelfHealStep): Boolean {
            val own = step.deleteOwnMemberIn
            val tombstone = step.cleanUpIn
            if (!step.clear) return true
            return (own == null || write { start.deleteOwnMember(uid, own) }) &&
                (tombstone == null || write { start.cleanUpDeleted(uid, tombstone) }) &&
                write { start.clear(uid) }
        }
    }
}
