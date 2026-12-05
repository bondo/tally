package dk.bjarkebjarke.tally.data.session

import com.google.firebase.FirebaseException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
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
class FirebaseAuthentication(
    private val auth: FirebaseAuth,
) : SessionState,
    Authentication,
    AccountProfiles {
    /** The app's session (M1-88): the default Firebase app's Auth. */
    constructor() : this(FirebaseAuth.getInstance())

    /** Firebase reports the state as soon as the flow is collected, then every sign-in and sign-out. */
    override fun signedIn(): Flow<Boolean> =
        callbackFlow {
            val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser != null) }
            auth.addAuthStateListener(listener)
            awaitClose { auth.removeAuthStateListener(listener) }
        }.conflate().distinctUntilChanged()

    override suspend fun signInWithGoogle(idToken: String): GoogleSignInResult {
        // Firebase's credential throws on an empty token, and Authentication throws nothing.
        if (idToken.isEmpty()) return GoogleSignInResult.Failed
        return try {
            auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
            GoogleSignInResult.SignedIn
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
