package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult.Deleted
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
    /** The deletion marker (M1-32.4) is kept, so the deletion finishes at the next start; false once Deleted. */
    val resumes: Boolean,
)

/** What [DeleteAccount] does on this phone: the [marker] (M1-32.4), and the [signOut] steps after the Auth delete. */
class DeletionPhone(
    val signOut: SignOut,
    val marker: DeletionMarker,
)

/** What "Delete account" shows first (AUTH-04): the confirm (wireframe 19) or transfer first (wireframe 38). */
enum class DeleteAccountCheck { Confirm, TransferFirst, NeedsConnection, Failed }

/**
 * "Delete account" (AUTH-04) in the order of PLAN 3.1 Account deletion: the recent sign-in ([Reauthentication]), then
 * the household step until the server says the caller has no household (a plain member anonymises, then leaves, which
 * unshares their lists; the last member anonymises, then deletes the household, its cleanup and the clear of
 * `householdId` included; a tombstone or a removal an earlier run left is settled as the start-up self-heal settles it,
 * [selfHealStep]); then the delete of every own list, `users/{uid}`, the Auth user, and the sign-out steps 2-6
 * ([SignOut.discardingUnsentChanges]). The anonymise (M2-24) nulls the caller's uid on the items of other people's
 * lists shared with the household while the caller may still write them; once removed, or under a tombstone, they may
 * not, and the lazy anonymise of a member who opens the list does it (Q1 A, M2-25). The household and list steps read
 * the server first and the last two are safe to repeat, so a run that stopped anywhere (a crash, a failed write) goes
 * on from there when run again, and a list step that finished finds nothing left to write (P7). Offline nothing is
 * asked and nothing written (SYNC-03). An owner with other members transfers first (wireframe 38), with nothing
 * written unless another member made the caller owner during their leave (after the anonymise); the membership of one
 * who joins between the read and the Delete household is deleted with it, as in Delete household. M1-32.4: the marker
 * saved between the sign-in and the first write lets the next start go on ([resume]), also day after day while the
 * history of the own lists is too long for one ([DeleteAccountResult.NextDay], AUTH-04.5); the account goes last.
 * With the anonymise go the caller's own logs on those lists: they are closed, before the leave (M3-13).
 */
class DeleteAccount(
    private val connectivity: Connectivity,
    private val start: HouseholdStart,
    private val households: Households,
    private val deletion: AccountDeletion,
    private val reauthentication: Reauthentication,
    phone: DeletionPhone,
) {
    private val signOut = phone.signOut
    private val marker = phone.marker

    /** Whether a deletion of the signed-in user is unfinished (M1-32.4's marker): signing out cancels it. */
    suspend fun isUnfinished(): Boolean = start.signedInUid()?.let { marker.uid() == it } == true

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

    /**
     * The deletion after [signIn], then the marker's save; also how to go on after a run that did not end Deleted.
     * [deleting] is called once the sign-in has passed.
     */
    suspend operator fun invoke(
        signIn: RecentSignIn,
        deleting: () -> Unit = {},
    ): DeleteAccountRun {
        val uid = start.signedInUid()
        val before =
            when {
                !connectivity.isOnline() -> DeleteAccountResult.NeedsConnection
                uid == null -> Failed
                else -> reauthentication.signIn(signIn)
            }
        if (before != null || uid == null) return ended(uid, before ?: Failed, wrote = false)
        deleting()
        return markedRun(uid)
    }

    /** Saves the marker (kept if it is [uid]'s already), then runs; a failed save writes nothing. */
    private suspend fun markedRun(uid: String): DeleteAccountRun {
        val marked = marker.uid() == uid
        val saved = marked || marker.save(uid)
        return if (saved) run(uid, marked) else ended(uid, Failed, wrote = false)
    }

    /**
     * The deletion once the code step accepted the code (AUTH-04.4, AUTH-09.3): the recent sign-in is done, so none is
     * asked for again; the marker is saved and the run goes on as after [invoke]'s sign-in.
     */
    suspend fun afterCode(): DeleteAccountRun {
        val uid = start.signedInUid()
        val before =
            when {
                !connectivity.isOnline() -> DeleteAccountResult.NeedsConnection
                uid == null -> Failed
                else -> null
            }
        return if (before != null || uid == null) ended(uid, before ?: Failed, wrote = false) else markedRun(uid)
    }

    /**
     * M1-32.4, at the start after the update gate, before the others: the deletion of the signed-in user that the
     * marker says may have written, from where it stopped, without asking for the sign-in (when Firebase wants one,
     * SignInAgain: the user signs in again and [invoke] goes on). Null when nobody is signed in or the marker is of no
     * one or another uid: nothing to finish. Offline it needs a connection, with nothing written and the marker kept.
     * [deleting] is called once the deletion goes on, before its first read.
     */
    suspend fun resume(deleting: () -> Unit = {}): DeleteAccountRun? {
        val uid = start.signedInUid()
        return when {
            uid == null || marker.uid() != uid -> {
                null
            }

            !connectivity.isOnline() -> {
                ended(uid, DeleteAccountResult.NeedsConnection, wrote = false)
            }

            else -> {
                deleting()
                run(uid, marked = true)
            }
        }
    }

    /** The end of a run for [uid]: it resumes when the marker is of [uid] and the account is not gone. */
    private suspend fun ended(
        uid: String?,
        result: DeleteAccountResult,
        wrote: Boolean,
    ) = DeleteAccountRun(result, wrote, resumes = uid != null && result != Deleted && marker.uid() == uid)

    /**
     * The steps after the recent sign-in for [uid], whose marker is saved. Transfer first deletes it (even after a
     * write), as does a run that wrote nothing unless an earlier run did ([marked]); after Deleted the sign-out does.
     * A failed delete keeps it: the next start then resumes a deletion the user asked for.
     */
    private suspend fun run(
        uid: String,
        marked: Boolean,
    ): DeleteAccountRun {
        val run = Run(uid)
        val result = run.leftHousehold() ?: run.gone()
        if (result == DeleteAccountResult.TransferFirst || (!run.wrote && !marked)) marker.delete()
        return ended(uid, result, run.wrote)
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

        /** The own lists, `users/{uid}`, then the Auth user, then the sign-out steps 2-6; with no household left. */
        suspend fun gone(): DeleteAccountResult =
            when (write { deletion.deleteOwnLists(uid) }) {
                OwnLists.Gone -> if (write { deletion.deleteUserDoc(uid) }) authUserGone() else Failed
                OwnLists.Waiting -> DeleteAccountResult.NextDay
                OwnLists.Left -> Failed
            }

        private suspend fun authUserGone(): DeleteAccountResult =
            when (write { deletion.deleteAuthUser() }) {
                // Firebase signed out with the Auth user; SignedOutCleanup retries a failed clear (only the clear).
                DeletionAnswer.Done -> DeleteAccountResult.Deleted.also { signOut.discardingUnsentChanges(true) }

                DeletionAnswer.RecentSignInRequired -> DeleteAccountResult.SignInAgain

                DeletionAnswer.NoConnection -> DeleteAccountResult.NeedsConnection

                else -> Failed
            }

        /** One step out of the household in [facts]: null to read again, or how the deletion ends. */
        private suspend fun step(facts: HouseholdFacts.InHousehold): DeleteAccountResult? {
            val id = facts.householdId
            val live = facts.household as? HouseholdDoc.Live
            return when {
                live == null -> {
                    Failed.takeUnless { settled(selfHealStep(uid, facts, copy = null)) }
                }

                live.ownerUid != uid -> {
                    anonymised(id) ?: Failed.takeIf { write { households.leave(id) } in NOT_LEFT }
                }

                else -> {
                    owned(id)
                }
            }
        }

        /** The own-uid anonymise on the lists shared with [id], the live household of [uid]: null once done. */
        private suspend fun anonymised(id: String): DeleteAccountResult? =
            Failed.takeUnless { write { deletion.anonymiseOwnItems(uid, id) } }

        /**
         * [uid] owns the live household [id]: the last member anonymises, then deletes it; one with other members
         * transfers first.
         */
        private suspend fun owned(id: String): DeleteAccountResult? =
            when (deletion.hasOtherMembers(uid, id)) {
                false -> anonymised(id) ?: Failed.takeIf { write { households.deleteHousehold(id) } in NOT_DELETED }
                true -> DeleteAccountResult.TransferFirst
                null -> Failed
            }

        /**
         * A tombstone's or a removal's writes as the self-heal's: the owner's cleanup, the unshare of the own lists,
         * the delete of the own invites (#281), P6's delete, then the clear; none when the reads disagree (a removal
         * between).
         */
        private suspend fun settled(step: SelfHealStep): Boolean {
            val own = step.deleteOwnMemberIn
            val tombstone = step.cleanUpIn
            val shared = step.unshareIn
            val invites = step.deleteInvitesIn
            if (!step.clear) return true
            return (tombstone == null || write { start.cleanUpDeleted(uid, tombstone) }) &&
                (shared == null || write { start.unshareOwnLists(uid, shared) }) &&
                (invites == null || write { start.deleteOwnInvites(uid, invites) }) &&
                (own == null || write { start.deleteOwnMember(uid, own) }) &&
                write { start.clear(uid) }
        }
    }
}

/** The household is still there, or [NOT_LEFT] still a member: read again it is the same, so the deletion ends. */
private val NOT_DELETED = setOf(Deletion.Failed, Deletion.NoRoom)
private val NOT_LEFT = setOf(Leaving.Failed, Leaving.NoRoom)
