package dk.bjarkebjarke.tally.data.session

import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseException
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthMultiFactorException
import com.google.firebase.auth.MultiFactorAssertion
import com.google.firebase.auth.MultiFactorInfo
import com.google.firebase.auth.MultiFactorResolver
import com.google.firebase.auth.MultiFactorSession
import com.google.firebase.auth.TotpMultiFactorGenerator
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-49.3.2 AUTH-09.3

/**
 * M2-49.3.2: what `signIn` hands over to `resolve`, with a hand-made `MultiFactorResolver` (the Auth emulator does not
 * exercise TOTP): a waiting sign-in is finished by a right code, kept for a wrong one, spent once it is finished, and
 * dropped by the next sign-in. On the phone, not the JVM: the Firebase classes need Android.
 */
@RunWith(AndroidJUnit4::class)
class SecondFactorResolveTest {
    private lateinit var auth: FirebaseAuth

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        auth =
            FirebaseAuth.getInstance(FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext))
    }

    /** A sign-in that Firebase stops for [resolver], or one that fails with [failure]. */
    private fun stopped(resolver: MultiFactorResolver) =
        FirebasePasswordAuthentication(auth) { _, _ ->
            throw FirebaseAuthMultiFactorException("ERROR_MFA_REQUIRED", "second factor", resolver)
        }

    @Test
    fun aRightCodeFinishesTheWaitingSignInOnceAndItIsThenSpent() =
        runBlocking {
            val resolver = Resolver(hints = listOf(TotpHint), outcomes = ArrayDeque(listOf(Outcome.Accepted)))
            val authentication = stopped(resolver)

            assertEquals(PasswordAnswer.SecondFactorRequired, authentication.signIn("a@example.com", "x"))
            assertEquals(TotpAnswer.Done, authentication.resolve(CODE))
            assertEquals(listOf("123456"), resolver.codes)
            assertEquals(TotpAnswer.NotSignedIn, authentication.resolve(CODE))
        }

    @Test
    fun aWrongCodeKeepsTheWaitingSignInForAnotherTry() =
        runBlocking {
            val resolver =
                Resolver(hints = listOf(TotpHint), outcomes = ArrayDeque(listOf(Outcome.WrongCode, Outcome.Accepted)))
            val authentication = stopped(resolver)
            authentication.signIn("a@example.com", "x")

            assertEquals(TotpAnswer.WrongCode, authentication.resolve(CODE))
            assertEquals(TotpAnswer.Done, authentication.resolve(CODE))
        }

    @Test
    fun aSignInWithoutATotpFactorCannotBeResolved() =
        runBlocking {
            val authentication = stopped(Resolver(hints = emptyList(), outcomes = ArrayDeque()))
            authentication.signIn("a@example.com", "x")

            assertEquals(TotpAnswer.Failed, authentication.resolve(CODE))
        }

    @Test
    fun theNextSignInDropsAWaitingOne() =
        runBlocking {
            var stop = true
            val resolver = Resolver(hints = listOf(TotpHint), outcomes = ArrayDeque(listOf(Outcome.Accepted)))
            val authentication =
                FirebasePasswordAuthentication(auth) { _, _ ->
                    if (stop) throw FirebaseAuthMultiFactorException("ERROR_MFA_REQUIRED", "second factor", resolver)
                    throw FirebaseException("internal")
                }
            authentication.signIn("a@example.com", "x")
            stop = false

            assertEquals(PasswordAnswer.Failed, authentication.signIn("a@example.com", "x"))
            assertEquals(TotpAnswer.NotSignedIn, authentication.resolve(CODE))
        }

    private enum class Outcome { Accepted, WrongCode }

    private class Resolver(
        private val hints: List<MultiFactorInfo>,
        private val outcomes: ArrayDeque<Outcome>,
    ) : MultiFactorResolver() {
        val codes = mutableListOf<String>()

        override fun writeToParcel(
            dest: Parcel,
            flags: Int,
        ) = Unit

        override fun getHints(): List<MultiFactorInfo> = hints

        override fun getSession(): MultiFactorSession = error("not used")

        override fun getFirebaseAuth(): FirebaseAuth = error("not used")

        override fun resolveSignIn(assertion: MultiFactorAssertion): Task<AuthResult> {
            codes += CODE.digits
            return when (outcomes.removeFirst()) {
                Outcome.Accepted -> {
                    Tasks.forResult(null)
                }

                Outcome.WrongCode -> {
                    Tasks.forException(
                        FirebaseAuthInvalidCredentialsException("ERROR_INVALID_VERIFICATION_CODE", "wrong"),
                    )
                }
            }
        }
    }

    private object TotpHint : MultiFactorInfo() {
        override fun writeToParcel(
            dest: Parcel,
            flags: Int,
        ) = Unit

        override fun getEnrollmentTimestamp(): Long = 0L

        override fun getDisplayName(): String = "Authenticator"

        override fun getFactorId(): String = TotpMultiFactorGenerator.FACTOR_ID

        override fun getUid(): String = "hint-uid"

        override fun toJson(): JSONObject = JSONObject()
    }

    private companion object {
        val CODE = checkNotNull(TotpCode.parse("123456"))
    }
}
