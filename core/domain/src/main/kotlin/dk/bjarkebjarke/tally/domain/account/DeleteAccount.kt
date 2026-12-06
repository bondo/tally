package dk.bjarkebjarke.tally.domain.account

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
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SignOut

/**
 * The Firebase calls account deletion adds (AUTH-04, PLAN 3.1 Account deletion); M1-32.2 implements them. An
 * implementation throws nothing but `CancellationException`.
 */
interface AccountDeletion {
    /**
     * Signs the signed-in user in again with a Google ID token, the recent sign-in Firebase wants before the delete;
     * [DeletionAnswer.Refused] for another Google account than the signed-in one.
     */
    suspend fun reauthenticateWithGoogle(idToken: String): DeletionAnswer

    /** Whether [householdId] has a member besides [uid], read from the server; null when the read failed. */
    suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ): Boolean?

    /** Deletes [uid]'s `users/{uid}`, which the rules allow once its `householdId` is null; false when it failed. */
    suspend fun deleteUserDoc(uid: String): Boolean

    /** Deletes the signed-in Auth user, which signs it out on this phone too. */
    suspend fun deleteAuthUser(): DeletionAnswer
}

/** What Firebase answered to a call of [AccountDeletion]; [RecentSignInRequired]: the last sign-in is not recent. */
enum class DeletionAnswer { Done, Refused, RecentSignInRequired, TooManyAttempts, NoConnection, Failed }

/** The recent sign-in before the deletion, by the account's method (AUTH-04). The second factor is M1-23's. */
sealed interface RecentSignIn {
    data class Password(
        val password: String,
    ) : RecentSignIn {
        override fun toString() = "Password(***)"
    }

    /** The account picker, then Firebase with the picked account's ID token. */
    data object Google : RecentSignIn
}

/** What "Delete account" shows first (AUTH-04): the confirm (wireframe 19) or transfer first (wireframe 38). */
enum class DeleteAccountCheck { Confirm, TransferFirst, NeedsConnection, Failed }

/**
 * How a deletion ended. [Deleted]: the account is gone and the phone signed out. [TransferFirst]: the caller owns a
 * household with other members, and nothing was written. [WrongPassword], [WrongAccount] (another Google account),
 * [Cancelled] (the picker closed) and [TooManyAttempts]: the recent sign-in did not happen, and nothing was written.
 * [SignInAgain]: Firebase wants a recent sign-in for the Auth user's delete. A deletion that ends in any but [Deleted]
 * can be run again, and it goes on from where it stopped.
 */
enum class DeleteAccountResult {
    Deleted,
    TransferFirst,
    WrongPassword,
    WrongAccount,
    Cancelled,
    SignInAgain,
    TooManyAttempts,
    NeedsConnection,
    Failed,
}

/**
 * The recent sign-in before the deletion's first write (AUTH-04; PLAN 3.1 Account deletion), so a refused one leaves
 * nothing half-done: the password through the re-auth of M1-22.1, or the account picker and then Firebase with the
 * picked account's ID token. M1-23 adds the second factor.
 */
class Reauthentication(
    private val passwords: PasswordAuthentication,
    private val credentials: GoogleCredentials,
    private val deletion: AccountDeletion,
) {
    /** Null once signed in again; otherwise how the deletion ends, with nothing written. An empty password is wrong. */
    suspend fun signIn(again: RecentSignIn): DeleteAccountResult? =
        when (again) {
            is RecentSignIn.Password -> {
                if (again.password.isEmpty()) {
                    DeleteAccountResult.WrongPassword
                } else {
                    notSignedIn(passwords.reauthenticate(again.password))
                }
            }

            RecentSignIn.Google -> {
                when (val picked = credentials.idToken()) {
                    is GoogleIdToken.Picked -> notSignedIn(deletion.reauthenticateWithGoogle(picked.token))
                    GoogleIdToken.Cancelled -> DeleteAccountResult.Cancelled
                    GoogleIdToken.NoAccount, GoogleIdToken.Failed -> DeleteAccountResult.Failed
                }
            }
        }
}

private fun notSignedIn(answer: PasswordAnswer): DeleteAccountResult? =
    when (answer) {
        PasswordAnswer.Done -> null
        PasswordAnswer.Refused -> DeleteAccountResult.WrongPassword
        PasswordAnswer.TooManyAttempts -> DeleteAccountResult.TooManyAttempts
        PasswordAnswer.NoConnection -> DeleteAccountResult.NeedsConnection
        else -> DeleteAccountResult.Failed
    }

private fun notSignedIn(answer: DeletionAnswer): DeleteAccountResult? =
    when (answer) {
        DeletionAnswer.Done -> null
        DeletionAnswer.Refused -> DeleteAccountResult.WrongAccount
        DeletionAnswer.TooManyAttempts -> DeleteAccountResult.TooManyAttempts
        DeletionAnswer.NoConnection -> DeleteAccountResult.NeedsConnection
        else -> DeleteAccountResult.Failed
    }

/**
 * "Delete account" (AUTH-04) in the order of PLAN 3.1 Account deletion: the recent sign-in ([Reauthentication]), then
 * the household step until the server says the caller has no household (a plain member leaves; the last member deletes
 * the household, its cleanup and the clear of `householdId` included; a tombstone or a removal an earlier run left is
 * settled as the start-up self-heal settles it, [selfHealStep]); then `users/{uid}`, then the Auth user, then the
 * sign-out steps 2-6 ([SignOut.discardingUnsentChanges]). Each step reads the server first, so a run that stopped
 * anywhere (a crash, a failed write) goes on from there when run again (P7). An owner with other members transfers
 * first, and nothing is written (wireframe 38); one who joins between the read and the Delete household is deleted
 * with it, as in Delete household. M2 adds the list steps: the anonymising before the leave, the own lists after it.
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

    /** The deletion after [signIn]; also the way to go on after a run that ended in anything but Deleted. */
    suspend operator fun invoke(signIn: RecentSignIn): DeleteAccountResult {
        val uid = start.signedInUid()
        return when {
            !connectivity.isOnline() -> DeleteAccountResult.NeedsConnection
            uid == null -> DeleteAccountResult.Failed
            else -> reauthentication.signIn(signIn) ?: leftHousehold(uid) ?: gone(uid)
        }
    }

    /** `users/{uid}`, then the Auth user, then the sign-out steps 2-6; with no household left. */
    private suspend fun gone(uid: String): DeleteAccountResult =
        if (!deletion.deleteUserDoc(uid)) {
            DeleteAccountResult.Failed
        } else {
            when (deletion.deleteAuthUser()) {
                DeletionAnswer.Done -> DeleteAccountResult.Deleted.also { signOut.discardingUnsentChanges() }
                DeletionAnswer.RecentSignInRequired -> DeleteAccountResult.SignInAgain
                DeletionAnswer.NoConnection -> DeleteAccountResult.NeedsConnection
                else -> DeleteAccountResult.Failed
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

    /** Null once the server says [uid] has no household; otherwise how the deletion ends, after [tries] steps. */
    private suspend fun leftHousehold(
        uid: String,
        tries: Int = WRITE_ATTEMPTS,
    ): DeleteAccountResult? =
        when (val facts = start.read(uid)) {
            null -> {
                DeleteAccountResult.Failed
            }

            HouseholdFacts.NoHousehold -> {
                null
            }

            is HouseholdFacts.InHousehold -> {
                step(uid, facts) ?: if (tries > 1) leftHousehold(uid, tries - 1) else DeleteAccountResult.Failed
            }
        }

    /** One step out of the household in [facts]: null to read again, or how the deletion ends. */
    private suspend fun step(
        uid: String,
        facts: HouseholdFacts.InHousehold,
    ): DeleteAccountResult? {
        val id = facts.householdId
        val failed = DeleteAccountResult.Failed
        val live = facts.household as? HouseholdDoc.Live
        return when {
            live == null -> {
                failed.takeUnless { settled(uid, selfHealStep(uid, facts, copy = null)) }
            }

            live.ownerUid != uid -> {
                failed.takeIf { households.leave(id) == Leaving.Failed }
            }

            else -> {
                when (othersStay(uid, facts)) {
                    false -> failed.takeIf { households.deleteHousehold(id) == Deletion.Failed }
                    true -> DeleteAccountResult.TransferFirst
                    null -> failed
                }
            }
        }
    }

    /** A tombstone's or a removal's writes as the self-heal does them: P6 or the owner's cleanup, then the clear. */
    private suspend fun settled(
        uid: String,
        step: SelfHealStep,
    ): Boolean {
        val own = step.deleteOwnMemberIn
        val tombstone = step.cleanUpIn
        return (own == null || start.deleteOwnMember(uid, own)) &&
            (tombstone == null || start.cleanUpDeleted(uid, tombstone)) &&
            step.clear &&
            start.clear(uid)
    }
}
