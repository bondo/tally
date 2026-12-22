package dk.bjarkebjarke.tally.data.session

import com.google.firebase.FirebaseException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthMultiFactorException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

/**
 * The session on this phone, from Firebase Authentication (M1-14). Firebase keeps the signed-in user on the phone, so
 * signed in stays signed in across restarts and offline (AUTH-02).
 */
class FirebaseAuthentication internal constructor(
    private val auth: FirebaseAuth,
    private val pending: PendingSecondFactor,
    private val signInCall: suspend (credential: AuthCredential) -> Unit,
) : SessionState,
    Authentication,
    AccountProfiles {
    constructor(auth: FirebaseAuth, pending: PendingSecondFactor = PendingSecondFactor()) : this(
        auth,
        pending,
        { credential -> auth.signInWithCredential(credential).await() },
    )

    /** The app's session (M1-88): the default Firebase app's Auth. */
    constructor(pending: PendingSecondFactor) : this(FirebaseAuth.getInstance(), pending)

    /** Firebase reports the state as soon as the flow is collected, then every sign-in and sign-out. */
    override fun signedIn(): Flow<Boolean> =
        callbackFlow {
            val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser != null) }
            auth.addAuthStateListener(listener)
            awaitClose { auth.removeAuthStateListener(listener) }
        }.conflate().distinctUntilChanged()

    override suspend fun signInWithGoogle(idToken: String): GoogleSignInResult {
        pending.resolver = null
        // Firebase's credential throws on an empty token, and Authentication throws nothing.
        if (idToken.isEmpty()) return GoogleSignInResult.Failed
        return try {
            signInCall(GoogleAuthProvider.getCredential(idToken, null))
            GoogleSignInResult.SignedIn
        } catch (expected: FirebaseAuthMultiFactorException) {
            pending.resolver = expected.resolver
            GoogleSignInResult.SecondFactorNeeded
        } catch (failure: FirebaseException) {
            googleAnswer(failure)
        }
    }

    override fun signOut() = auth.signOut()

    /** [AccountProfile.hasPassword]: the account has Firebase's password provider (M1-22.1). */
    override fun current(): AccountProfile =
        auth.currentUser.let { user ->
            AccountProfile(
                name = user?.displayName?.ifBlank { null },
                email = user?.email,
                hasPassword = user?.providerData.orEmpty().any { it.providerId == EmailAuthProvider.PROVIDER_ID },
            )
        }
}

/**
 * Firebase's exception after a Google sign-in as a [GoogleSignInResult] (M1-130). Firebase does not trust the Google
 * account for an email that has a password account (any but `@gmail.com`): that is the collision. Anything else (a
 * refused token, no network, too many attempts, a disabled account) is [GoogleSignInResult.Failed].
 */
internal fun googleAnswer(failure: FirebaseException): GoogleSignInResult =
    if (failure is FirebaseAuthUserCollisionException &&
        failure.errorCode == "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL"
    ) {
        GoogleSignInResult.EmailHasPasswordAccount
    } else {
        GoogleSignInResult.Failed
    }
