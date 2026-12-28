package dk.bjarkebjarke.tally.data.session

import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.TotpMultiFactorGenerator
import com.google.firebase.auth.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.domain.session.TotpStart
import kotlinx.coroutines.tasks.await
import dk.bjarkebjarke.tally.domain.session.TotpSecret as DomainSecret

/**
 * TOTP as the second factor of the signed-in user over Firebase Authentication (M2-49.2, AUTH-09): `MultiFactor`
 * `getSession`, `TotpMultiFactorGenerator.generateSecret` and `getAssertionForEnrollment`, `enroll` and `unenroll`. The
 * key of the last start waits here for [finishEnrollment], so a wrong code can be tried again with the same key.
 */
class FirebaseTotpMultiFactor(
    private val auth: FirebaseAuth,
) : TotpMultiFactor {
    constructor() : this(FirebaseAuth.getInstance())

    private var pending: TotpSecret? = null

    override suspend fun startEnrollment(): TotpStart {
        pending = null
        val user = auth.currentUser
        val email = user?.email
        if (user == null || email == null) return TotpStart(TotpAnswer.NotSignedIn)
        return try {
            val secret = TotpMultiFactorGenerator.generateSecret(user.multiFactor.session.await()).await()
            val key = DomainSecret.parse(secret.sharedSecretKey)
            if (key == null) {
                TotpStart(TotpAnswer.Failed)
            } else {
                pending = secret
                TotpStart(TotpAnswer.Done, TotpSetup(key, email))
            }
        } catch (expected: FirebaseException) {
            TotpStart(totpAnswer(expected))
        } catch (expected: IllegalArgumentException) {
            // The SDK fails the task with this, not a FirebaseException, on a key answer that has a part missing.
            TotpStart(TotpAnswer.Failed)
        }
    }

    override suspend fun finishEnrollment(code: TotpCode): TotpAnswer {
        val user = auth.currentUser
        val secret = pending
        return when {
            user == null -> {
                TotpAnswer.NotSignedIn
            }

            secret == null -> {
                TotpAnswer.Failed
            }

            else -> {
                totpAnswerOf {
                    val assertion = TotpMultiFactorGenerator.getAssertionForEnrollment(secret, code.digits)
                    user.multiFactor.enroll(assertion, FACTOR_NAME).await()
                    pending = null
                }
            }
        }
    }

    override suspend fun isEnrolled(): Boolean = auth.currentUser?.let { totpFactor(it) } != null

    override suspend fun unenroll(): TotpAnswer {
        val user = auth.currentUser ?: return TotpAnswer.NotSignedIn
        val factor = totpFactor(user)
        return if (factor == null) TotpAnswer.Done else totpAnswerOf { user.multiFactor.unenroll(factor).await() }
    }
}

/**
 * The factor's name on the account. It is account data, not UI text: no screen of Tally shows it. The SDK demands one:
 * without it `enroll` throws on a thread of the SDK, which ends the app (M2-395, issue 1819).
 */
private const val FACTOR_NAME = "Authenticator app"

private fun totpFactor(user: FirebaseUser) =
    user.multiFactor.enrolledFactors.firstOrNull { it.factorId == TotpMultiFactorGenerator.FACTOR_ID }

/** [call]'s outcome as a [TotpAnswer]: [TotpAnswer.Done] when it returns. */
internal suspend fun totpAnswerOf(call: suspend () -> Unit): TotpAnswer =
    try {
        call()
        TotpAnswer.Done
    } catch (expected: FirebaseException) {
        totpAnswer(expected)
    }

/**
 * Firebase's exception as a [TotpAnswer]. `ERROR_OPERATION_NOT_ALLOWED` is the project refusing the enrollment (TOTP
 * not enabled, owner decision 7626168106 on #808): the screens show it as a clear error, and the owner decides what
 * to change. `ERROR_INVALID_VERIFICATION_CODE` is a code the server did not accept.
 */
internal fun totpAnswer(failure: FirebaseException): TotpAnswer =
    when (failure) {
        is FirebaseNetworkException -> TotpAnswer.NoConnection
        is FirebaseTooManyRequestsException -> TotpAnswer.TooManyAttempts
        is FirebaseAuthRecentLoginRequiredException -> TotpAnswer.RecentLoginRequired
        is FirebaseAuthException -> authAnswer(failure.errorCode)
        else -> TotpAnswer.Failed
    }

private fun authAnswer(code: String): TotpAnswer =
    when (code) {
        "ERROR_OPERATION_NOT_ALLOWED" -> TotpAnswer.EnrollmentRefused
        "ERROR_INVALID_VERIFICATION_CODE" -> TotpAnswer.WrongCode
        "ERROR_REQUIRES_RECENT_LOGIN" -> TotpAnswer.RecentLoginRequired
        else -> TotpAnswer.Failed
    }
