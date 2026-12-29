package dk.bjarkebjarke.tally.data.session

import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthMultiFactorException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.MultiFactorAssertion
import com.google.firebase.auth.MultiFactorResolver
import com.google.firebase.auth.TotpMultiFactorGenerator
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Email and password over Firebase Authentication (M1-121: the calls of M1-15; M1-22.1: re-auth and a new password),
 * and the email-verified start gate (AUTH-06, M1-62; M1-129), on the session of the app's Auth.
 */
class FirebasePasswordAuthentication internal constructor(
    private val auth: FirebaseAuth,
    private val signInCall: suspend (email: String, password: String) -> Unit,
    private val reauthenticateCall: suspend (
        user: FirebaseUser,
        credential: AuthCredential,
    ) -> Unit = { user, credential ->
        user.reauthenticate(credential).await()
    },
    private val signInAssertion: (enrollmentId: String, code: String) -> MultiFactorAssertion = { id, code ->
        TotpMultiFactorGenerator.getAssertionForSignIn(id, code)
    },
    /** The resolver of the sign-in or re-auth that waits for its code, until accepted. */
    private val pending: PendingSecondFactor = PendingSecondFactor(),
) : PasswordAuthentication,
    EmailVerification,
    SecondFactorResolver {
    /** Of the instance, not of one collection: the gate is collected again after the app was in the background. */
    private val claimed = ClaimedVerified()

    constructor(auth: FirebaseAuth, pending: PendingSecondFactor = PendingSecondFactor()) : this(
        auth,
        signInCall = { email, password -> auth.signInWithEmailAndPassword(email, password).await() },
        pending = pending,
    )

    /** The app's: on the default Firebase app's Auth. */
    constructor(pending: PendingSecondFactor) : this(FirebaseAuth.getInstance(), pending)

    override suspend fun createUser(
        email: String,
        password: String,
    ) = answer { auth.createUserWithEmailAndPassword(email, password).await() }

    /** An account with two-step verification waits for its code: the resolver is kept for [resolve] (M2-49.3.2). */
    override suspend fun signIn(
        email: String,
        password: String,
    ): PasswordAnswer {
        pending.resolver = null
        return answer(
            onSecondFactor = { pending.resolver = it },
        ) { signInCall(email, password) }
    }

    override val signedInEmailVerified get() = auth.currentUser?.isEmailVerified == true

    override fun useAppLanguage() = auth.useAppLanguage()

    override suspend fun sendEmailVerification(): PasswordAnswer {
        val user = auth.currentUser ?: return PasswordAnswer.NotSignedIn
        return answer { user.sendEmailVerification().await() }
    }

    override suspend fun sendPasswordReset(email: String) = answer { auth.sendPasswordResetEmail(email).await() }

    /** Once verified, a new ID token at once: the rules' `email_verified` and [verified] see it now, not later. */
    override suspend fun reloadEmailVerified(): PasswordAnswer {
        val user = auth.currentUser ?: return PasswordAnswer.NotSignedIn
        var verified = false
        val answer =
            answer {
                user.reload().await()
                verified = user.isEmailVerified
                if (verified) user.getIdToken(true).await()
            }
        return if (answer == PasswordAnswer.Done && !verified) PasswordAnswer.NotVerified else answer
    }

    /**
     * With the account's own email, so the credential is always for this user. An account with two-step verification
     * waits for its code: the resolver is kept for [resolve], and the next re-auth drops it (M2-49.3.3, AUTH-04.4).
     */
    override suspend fun reauthenticate(password: String): PasswordAnswer {
        pending.resolver = null
        val user = auth.currentUser
        val email = user?.email ?: return PasswordAnswer.NotSignedIn
        return answer(
            onSecondFactor = { pending.resolver = it },
        ) { reauthenticateCall(user, EmailAuthProvider.getCredential(email, password)) }
    }

    /** Completes whatever waits for its code, from a password or a Google sign-in or re-auth (M2-49.3.2, M2-49.3.3). */
    override suspend fun resolve(code: TotpCode): TotpAnswer {
        val resolver = pending.resolver ?: return TotpAnswer.NotSignedIn
        val hint = resolver.hints.firstOrNull { it.factorId == TotpMultiFactorGenerator.FACTOR_ID }
        return if (hint == null) {
            TotpAnswer.Failed
        } else {
            totpAnswerOf {
                resolver.resolveSignIn(signInAssertion(hint.uid, code.digits)).await()
                pending.resolver = null
            }
        }
    }

    override suspend fun updatePassword(newPassword: String): PasswordAnswer {
        val user = auth.currentUser ?: return PasswordAnswer.NotSignedIn
        return answer { user.updatePassword(newPassword).await() }
    }

    /**
     * The `email_verified` claim of the signed-in user's ID token, which the rules check, so the gate does not open
     * before they would allow the user's writes (but see M2-342 below); false while nobody is signed in. Firebase
     * calls the listener at every sign-in, sign-out and new token. Offline with an expired token the claim cannot be
     * read: then the email as last read, or what the last token that was read said (M2-400). A claim that says
     * verified before the email as last read does reloads the user, beside the gate (M2-366).
     * A start with an expired token does not wait for the new one when the email as last read is verified (M2-342).
     */
    override fun verified(): Flow<Boolean> =
        gateAnswers(
            callbackFlow {
                val listener = FirebaseAuth.IdTokenListener { trySend(Unit) }
                auth.addIdTokenListener(listener)
                awaitClose { auth.removeIdTokenListener(listener) }
            }.conflate(),
            ::tokenRead,
        )

    private fun tokenRead(): TokenRead {
        val user = auth.currentUser ?: return TokenRead(early = false) { false }
        val token = user.getIdToken(false) // already complete when the token on the phone still holds
        return TokenRead(early = !token.isComplete && user.isEmailVerified) {
            claimOrLastRead({
                val claim = token.await().claims["email_verified"]
                // M2-366: not awaited, so the start never waits. A lost connection leaves it to the
                // next token; an account that is disabled or gone is signed out by the SDK, as at a token refresh.
                rememberVerified(claim, user.isEmailVerified) { user.reload() }
                claimed.read(user.uid, claim)
                claim
            }) { user.isEmailVerified || claimed.holds(user.uid) }
        }
    }
}

/**
 * M2-400: the user whose token, as last read, said verified. While a later token cannot be read, that still counts:
 * the reload that saves it on the phone (M2-366) may have failed or not be done. In memory only.
 */
internal class ClaimedVerified {
    @Volatile private var verifiedUid: String? = null

    fun read(
        uid: String,
        claim: Any?,
    ) {
        if (claim == true) {
            verifiedUid = uid
        } else if (verifiedUid == uid) {
            verifiedUid = null
        }
    }

    fun holds(uid: String) = verifiedUid == uid
}

/** One token event of the gate: its [answer], and whether [early] true may be said while that is still being read. */
internal class TokenRead(
    val early: Boolean,
    val answer: suspend () -> Boolean,
)

/**
 * M2-342: the gate over the token events. Only the first of each collection is a start and may say true early; its
 * token's answer follows, and the verify step comes then if that says otherwise. Later the gate waits for the claim
 * (M1-129).
 */
internal fun gateAnswers(
    events: Flow<Unit>,
    read: () -> TokenRead,
): Flow<Boolean> =
    flow {
        var start = true
        events.collect {
            val token = read()
            if (start && token.early) emit(true)
            start = false
            emit(token.answer())
        }
    }.distinctUntilChanged()

/**
 * [call]'s outcome as a [PasswordAnswer]: [PasswordAnswer.Done] when it returns; [PasswordAnswer.SecondFactorRequired]
 * when the account needs its second factor, with Firebase's resolver handed to [onSecondFactor].
 */
internal suspend fun answer(
    onSecondFactor: (MultiFactorResolver) -> Unit = {},
    call: suspend () -> Unit,
): PasswordAnswer =
    try {
        call()
        PasswordAnswer.Done
    } catch (expected: FirebaseAuthMultiFactorException) {
        onSecondFactor(expected.resolver)
        PasswordAnswer.SecondFactorRequired
    } catch (expected: FirebaseException) {
        passwordAnswer(expected)
    }

/**
 * The gate's answer (M1-129): the ID token's `email_verified` claim, true only as the JSON boolean; when the token
 * cannot be read (offline with an expired token) or its refresh stalls past [timeoutMs] (R1-01), the email as last
 * read, or an earlier claim for the same user ([ClaimedVerified]). That is safe: `isEmailVerified` only turns true
 * from a server reload, a claim comes in a token the server issued, the rules still check the real token, and a refresh
 * that ends later fires the ID-token listener, so the gate reads the real claim then.
 */
internal suspend fun claimOrLastRead(
    claim: suspend () -> Any?,
    timeoutMs: Long = TOKEN_TIMEOUT_MS,
    lastRead: () -> Boolean,
): Boolean =
    try {
        val read = withTimeoutOrNull(timeoutMs) { ClaimRead(claim()) } // null only on a timeout, never for no claim
        read?.let { it.value == true } ?: lastRead()
    } catch (expected: FirebaseException) {
        lastRead()
    }

private class ClaimRead(
    val value: Any?,
)

/**
 * M2-366: [reload] when the token says verified and the email as last read does not, so a later start that cannot read
 * a token finds it verified. Only the JSON boolean counts, as at the gate.
 */
internal fun rememberVerified(
    claim: Any?,
    lastRead: Boolean,
    reload: () -> Unit,
) {
    if (claim == true && !lastRead) reload()
}

/** As the update gate's fetch (MinVersion.kt): a stalled token refresh holds the start no longer than this. */
internal const val TOKEN_TIMEOUT_MS = 5_000L

/**
 * Firebase's exception as a [PasswordAnswer]. Enumeration protection makes every refused sign-in one
 * `ERROR_INVALID_CREDENTIAL`; a disabled account (or, without it, an unknown email) names the user: that is
 * [PasswordAnswer.AccountUnavailable] (#599), the rest [PasswordAnswer.Refused].
 */
internal fun passwordAnswer(failure: FirebaseException): PasswordAnswer =
    when (failure) {
        is FirebaseNetworkException -> {
            PasswordAnswer.NoConnection
        }

        is FirebaseTooManyRequestsException -> {
            PasswordAnswer.TooManyAttempts
        }

        is FirebaseAuthUserCollisionException -> {
            PasswordAnswer.EmailInUse
        }

        is FirebaseAuthInvalidUserException -> {
            PasswordAnswer.AccountUnavailable
        }

        is FirebaseAuthException -> {
            when (failure.errorCode) {
                "ERROR_INVALID_EMAIL" -> PasswordAnswer.InvalidEmail

                // The second is the project's password policy (M1.md R1), which the emulator does not have.
                "ERROR_WEAK_PASSWORD", "ERROR_PASSWORD_DOES_NOT_MEET_REQUIREMENTS" -> PasswordAnswer.WeakPassword

                "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD" -> PasswordAnswer.Refused

                else -> PasswordAnswer.Failed
            }
        }

        else -> {
            PasswordAnswer.Failed
        }
    }
