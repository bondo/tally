package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication

/**
 * The Firebase calls account deletion adds (AUTH-04, PLAN 3.1 Account deletion); M1-32.3 implements them, M2-24 the
 * list calls. An implementation throws nothing but `CancellationException`.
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

    /**
     * The own-uid anonymise (M2-40): `createdBy` and `updatedBy` nulled where they are [uid] on the items of every list
     * that another person created and shared with [householdId], and then the close of their logs there (M3-13); true
     * once nothing is left for [uid] to do there.
     */
    suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ): Boolean

    /** The delete of every list [uid] created, with all its items (M2-40) and its history (M3.md H11). */
    suspend fun deleteOwnLists(uid: String): OwnLists

    /** Deletes `users/{uid}` once its `householdId` is null; true when gone already, false when it failed. */
    suspend fun deleteUserDoc(uid: String): Boolean

    /** Deletes the signed-in Auth user, which signs it out on this phone too. */
    suspend fun deleteAuthUser(): DeletionAnswer
}

/**
 * How [AccountDeletion.deleteOwnLists] left the lists, the worst of them last. [Gone]: none is left. [Waiting]: what is
 * left waits only for a later day's budget for histories (M3.md H16). Their lists are flagged, so hidden for everyone;
 * but when a page without an answer ended the day before the deletion began, none is flagged yet, and the person's
 * other phone still shows them till that day. [Left]: one failed, so a run again is needed.
 */
enum class OwnLists { Gone, Waiting, Left }

/**
 * What Firebase answered to a call of [AccountDeletion]; [RecentSignInRequired]: the last sign-in is not recent.
 * [SecondFactorRequired]: the Google re-auth waits for the second factor's code (AUTH-04.4).
 */
enum class DeletionAnswer {
    Done,
    Refused,
    RecentSignInRequired,
    TooManyAttempts,
    NoConnection,
    SecondFactorRequired,
    Failed,
}

/** The recent sign-in before the deletion, by the account's method (AUTH-04); a second factor's code follows it. */
sealed interface RecentSignIn {
    data class Password(
        val password: String,
    ) : RecentSignIn {
        override fun toString() = "Password(***)"
    }

    /** The account picker, then Firebase with the picked account's ID token. */
    data object Google : RecentSignIn
}

/**
 * How a deletion ended. [Reauthentication] ends it before the first write, with nothing written: [WrongPassword],
 * [WrongAccount] (another Google account), [Cancelled] (the picker closed), [TooManyAttempts], [NeedsConnection] and
 * [Failed] (anything else). [DeleteAccount] adds its own: [Deleted] (the account is gone, which signs Firebase out; the
 * sign-out steps or SignedOutCleanup clear the phone's data), [TransferFirst] (the caller owns a household with other
 * members), [SignInAgain] (Firebase wants a recent sign-in for the Auth user's delete), [NextDay] (the history of the
 * own lists takes more than a day; nothing failed, and a start on a later day goes on, AUTH-04.5), and
 * [NeedsConnection] or [Failed] later in the run. [SecondFactorNeeded] ends it before the first write like the other
 * re-auth results: the password or the Google account was right and the account has two-step verification, so the code
 * step follows (AUTH-04.4, AUTH-09.3). A run that ends in any but [Deleted] can be run again, and it goes on from where
 * it stopped.
 */
enum class DeleteAccountResult {
    Deleted,
    TransferFirst,
    WrongPassword,
    WrongAccount,
    Cancelled,
    SignInAgain,
    NextDay,
    TooManyAttempts,
    NeedsConnection,
    SecondFactorNeeded,
    Failed,
}

/**
 * The recent sign-in before the deletion's first write (AUTH-04; PLAN 3.1 Account deletion), so a refused one leaves
 * nothing half-done: the password through the re-auth of M1-22.1, or the account picker and then Firebase with the
 * picked account's ID token. An account with two-step verification answers [DeleteAccountResult.SecondFactorNeeded]
 * (M2-49.3.3); [DeleteAccount.afterCode] goes on after its code (M2-49.3.4).
 */
class Reauthentication(
    private val passwords: PasswordAuthentication,
    private val credentials: GoogleCredentials,
    private val deletion: AccountDeletion,
) {
    /**
     * Null once signed in again; otherwise how the deletion ends, with nothing written. An empty password is wrong. The
     * caller checks the connection first (SYNC-03), so offline neither the picker nor Firebase is asked.
     */
    suspend fun signIn(again: RecentSignIn): DeleteAccountResult? =
        when (again) {
            is RecentSignIn.Password -> {
                if (again.password.isEmpty()) {
                    DeleteAccountResult.WrongPassword
                } else {
                    notSignedInAgain(passwords.reauthenticate(again.password))
                }
            }

            RecentSignIn.Google -> {
                when (val picked = credentials.idToken()) {
                    is GoogleIdToken.Picked -> notSignedInAgain(deletion.reauthenticateWithGoogle(picked.token))
                    GoogleIdToken.Cancelled -> DeleteAccountResult.Cancelled
                    GoogleIdToken.NoAccount, GoogleIdToken.Failed -> DeleteAccountResult.Failed
                }
            }
        }
}

private fun notSignedInAgain(answer: PasswordAnswer): DeleteAccountResult? =
    when (answer) {
        PasswordAnswer.Done -> null
        PasswordAnswer.Refused -> DeleteAccountResult.WrongPassword
        PasswordAnswer.TooManyAttempts -> DeleteAccountResult.TooManyAttempts
        PasswordAnswer.NoConnection -> DeleteAccountResult.NeedsConnection
        PasswordAnswer.SecondFactorRequired -> DeleteAccountResult.SecondFactorNeeded
        else -> DeleteAccountResult.Failed
    }

private fun notSignedInAgain(answer: DeletionAnswer): DeleteAccountResult? =
    when (answer) {
        DeletionAnswer.Done -> null
        DeletionAnswer.Refused -> DeleteAccountResult.WrongAccount
        DeletionAnswer.TooManyAttempts -> DeleteAccountResult.TooManyAttempts
        DeletionAnswer.NoConnection -> DeleteAccountResult.NeedsConnection
        DeletionAnswer.SecondFactorRequired -> DeleteAccountResult.SecondFactorNeeded
        else -> DeleteAccountResult.Failed
    }
