package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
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

/** The recent sign-in before the deletion (AUTH-04): the password's re-auth of M1-22.1, or Google's. */
@Suppress("UnusedPrivateProperty", "UnusedParameter") // justified: failing-test stub, implemented in the next commit
class Reauthentication(
    passwords: PasswordAuthentication,
    credentials: GoogleCredentials,
    deletion: AccountDeletion,
) {
    /** Null once signed in again; otherwise how the deletion ends, with nothing written. */
    fun signIn(again: RecentSignIn): DeleteAccountResult? = DeleteAccountResult.Failed
}

/** "Delete account" (AUTH-04) in the order of PLAN 3.1 Account deletion. */
@Suppress("UnusedPrivateProperty", "UnusedParameter") // justified: failing-test stub, implemented in the next commit
class DeleteAccount(
    connectivity: Connectivity,
    start: HouseholdStart,
    households: Households,
    deletion: AccountDeletion,
    reauthentication: Reauthentication,
    signOut: SignOut,
) {
    /** Before the confirm: whether the caller must transfer the household first. */
    fun check(): DeleteAccountCheck = DeleteAccountCheck.Failed

    /** The deletion after [signIn]. */
    operator fun invoke(signIn: RecentSignIn): DeleteAccountResult = DeleteAccountResult.Failed
}
