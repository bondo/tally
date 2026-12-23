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
import com.google.firebase.auth.PhoneMultiFactorGenerator
import com.google.firebase.auth.TotpMultiFactorGenerator
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.account.FirebaseAccountDeletion
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-49.3.2 AUTH-09.3
// trace: M2-49.3.3 AUTH-04.4 AUTH-09.3
// trace: M2-134 AUTH-04.4 AUTH-09.3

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

    /** The enrollment id and code each assertion was made from, as `resolve` handed them to Firebase. */
    private val assertions = mutableListOf<Pair<String, String>>()

    /** A sign-in that Firebase stops for [resolver]. */
    private fun stopped(resolver: MultiFactorResolver) =
        FirebasePasswordAuthentication(
            auth,
            signInCall = { _, _ ->
                throw FirebaseAuthMultiFactorException("ERROR_MFA_REQUIRED", "second factor", resolver)
            },
            signInAssertion = { id, code ->
                assertions += id to code
                TotpMultiFactorGenerator.getAssertionForSignIn(id, code)
            },
        )

    @Test
    fun aRightCodeFinishesTheWaitingSignInOnceAndItIsThenSpent() =
        runBlocking {
            val resolver =
                Resolver(
                    hints = listOf(Hint(TotpMultiFactorGenerator.FACTOR_ID)),
                    outcomes = ArrayDeque(listOf(Outcome.Accepted)),
                )
            val authentication = stopped(resolver)

            assertEquals(PasswordAnswer.SecondFactorRequired, authentication.signIn("a@example.com", "x"))
            assertEquals(TotpAnswer.Done, authentication.resolve(CODE))
            assertEquals(listOf("hint-uid" to "123456"), assertions)
            assertEquals(TotpAnswer.NotSignedIn, authentication.resolve(CODE))
        }

    @Test
    fun aWrongCodeKeepsTheWaitingSignInForAnotherTry() =
        runBlocking {
            val resolver =
                Resolver(
                    hints = listOf(Hint(TotpMultiFactorGenerator.FACTOR_ID)),
                    outcomes = ArrayDeque(listOf(Outcome.WrongCode, Outcome.Accepted)),
                )
            val authentication = stopped(resolver)
            authentication.signIn("a@example.com", "x")

            assertEquals(TotpAnswer.WrongCode, authentication.resolve(CODE))
            assertEquals(TotpAnswer.Done, authentication.resolve(CODE))
        }

    @Test
    fun aSignInWithoutATotpFactorCannotBeResolved() =
        runBlocking {
            val authentication =
                stopped(Resolver(hints = listOf(Hint(PhoneMultiFactorGenerator.FACTOR_ID)), outcomes = ArrayDeque()))
            authentication.signIn("a@example.com", "x")

            assertEquals(TotpAnswer.Failed, authentication.resolve(CODE))
        }

    @Test
    fun theNextSignInDropsAWaitingOne() =
        runBlocking {
            var stop = true
            val resolver =
                Resolver(
                    hints = listOf(Hint(TotpMultiFactorGenerator.FACTOR_ID)),
                    outcomes = ArrayDeque(listOf(Outcome.Accepted)),
                )
            val authentication =
                FirebasePasswordAuthentication(
                    auth,
                    signInCall = { _, _ ->
                        if (stop) {
                            throw FirebaseAuthMultiFactorException(
                                "ERROR_MFA_REQUIRED",
                                "second factor",
                                resolver,
                            )
                        }
                        throw FirebaseException("internal")
                    },
                )
            authentication.signIn("a@example.com", "x")
            stop = false

            assertEquals(PasswordAnswer.Failed, authentication.signIn("a@example.com", "x"))
            assertEquals(TotpAnswer.NotSignedIn, authentication.resolve(CODE))
        }

    /** A re-auth that Firebase stops for [resolver] while [stop] is set, and lets through after. */
    private fun reauthStopped(
        resolver: MultiFactorResolver,
        stop: () -> Boolean = { true },
    ) = FirebasePasswordAuthentication(
        auth,
        signInCall = { _, _ -> },
        reauthenticateCall = { _, _ ->
            if (stop()) throw FirebaseAuthMultiFactorException("ERROR_MFA_REQUIRED", "second factor", resolver)
        },
        signInAssertion = { id, code -> TotpMultiFactorGenerator.getAssertionForSignIn(id, code) },
    )

    private fun signedInUser() =
        runBlocking { auth.createUserWithEmailAndPassword("reauth-${System.nanoTime()}@example.com", PASSWORD).await() }

    @Test
    fun aReauthenticationStoppedForTheSecondFactorIsFinishedByTheRightCode() =
        runBlocking {
            signedInUser()
            val resolver =
                Resolver(
                    hints = listOf(Hint(TotpMultiFactorGenerator.FACTOR_ID)),
                    outcomes = ArrayDeque(listOf(Outcome.WrongCode, Outcome.Accepted)),
                )
            val authentication = reauthStopped(resolver)

            assertEquals(PasswordAnswer.SecondFactorRequired, authentication.reauthenticate(PASSWORD))
            assertEquals(TotpAnswer.WrongCode, authentication.resolve(CODE))
            assertEquals(TotpAnswer.Done, authentication.resolve(CODE))
            assertEquals(TotpAnswer.NotSignedIn, authentication.resolve(CODE))
        }

    @Test
    fun theNextReauthenticationDropsAWaitingOne() =
        runBlocking {
            signedInUser()
            var stop = true
            val resolver =
                Resolver(
                    hints = listOf(Hint(TotpMultiFactorGenerator.FACTOR_ID)),
                    outcomes = ArrayDeque(listOf(Outcome.Accepted)),
                )
            val authentication = reauthStopped(resolver) { stop }
            authentication.reauthenticate(PASSWORD)
            stop = false

            assertEquals(PasswordAnswer.Done, authentication.reauthenticate(PASSWORD))
            assertEquals(TotpAnswer.NotSignedIn, authentication.resolve(CODE))
        }

    @Test
    fun aReauthenticationWithNobodySignedInWaitsForNothing() =
        runBlocking {
            auth.signOut()
            val authentication = reauthStopped(Resolver(hints = emptyList(), outcomes = ArrayDeque()))

            assertEquals(PasswordAnswer.NotSignedIn, authentication.reauthenticate(PASSWORD))
            assertEquals(TotpAnswer.NotSignedIn, authentication.resolve(CODE))
        }

    /** M2-134: Google sign-in over the same waiting place; it throws what [stop] returns, if any. */
    private fun google(
        pending: PendingSecondFactor,
        stop: () -> FirebaseException?,
    ) = FirebaseAuthentication(auth, pending, signInCall = { _ -> stop()?.let { throw it } })

    private fun secondFactorNeeded(resolver: MultiFactorResolver) =
        FirebaseAuthMultiFactorException("ERROR_MFA_REQUIRED", "second factor", resolver)

    private fun totpResolver(vararg outcomes: Outcome) =
        Resolver(listOf(Hint(TotpMultiFactorGenerator.FACTOR_ID)), ArrayDeque(outcomes.toList()))

    @Test
    fun aGoogleSignInStoppedForTheSecondFactorIsFinishedByTheRightCode() =
        runBlocking {
            val pending = PendingSecondFactor()
            val passwords = FirebasePasswordAuthentication(auth, pending)
            val resolver = totpResolver(Outcome.WrongCode, Outcome.Accepted)
            val google = google(pending) { secondFactorNeeded(resolver) }

            assertEquals(GoogleSignInResult.SecondFactorNeeded, google.signInWithGoogle("token"))
            assertEquals(TotpAnswer.WrongCode, passwords.resolve(CODE))
            assertEquals(TotpAnswer.Done, passwords.resolve(CODE))
            assertEquals(TotpAnswer.NotSignedIn, passwords.resolve(CODE))
        }

    @Test
    fun theNextGoogleSignInDropsAWaitingOneAndAnotherFailureWaitsForNothing() =
        runBlocking {
            val pending = PendingSecondFactor()
            val passwords = FirebasePasswordAuthentication(auth, pending)
            var failure: FirebaseException = secondFactorNeeded(totpResolver())
            val google = google(pending) { failure }
            google.signInWithGoogle("token")
            failure = FirebaseException("internal")

            assertEquals(GoogleSignInResult.Failed, google.signInWithGoogle("token"))
            assertEquals(TotpAnswer.NotSignedIn, passwords.resolve(CODE))
        }

    @Test
    fun aGoogleReauthenticationStoppedForTheSecondFactorIsFinishedByTheRightCode() =
        runBlocking {
            signedInUser()
            val pending = PendingSecondFactor()
            val passwords = FirebasePasswordAuthentication(auth, pending)
            var failure: FirebaseException = secondFactorNeeded(totpResolver(Outcome.Accepted))
            val deletion =
                FirebaseAccountDeletion(
                    auth,
                    FirestoreSession { error("not used") },
                    pending,
                    reauthenticateCall = { _, _ -> throw failure },
                )

            assertEquals(DeletionAnswer.SecondFactorRequired, deletion.reauthenticateWithGoogle("token"))
            assertEquals(TotpAnswer.Done, passwords.resolve(CODE))

            failure = secondFactorNeeded(totpResolver())
            deletion.reauthenticateWithGoogle("token")
            failure = FirebaseException("internal")
            assertEquals(DeletionAnswer.Failed, deletion.reauthenticateWithGoogle("token"))
            assertEquals(TotpAnswer.NotSignedIn, passwords.resolve(CODE))
        }

    private enum class Outcome { Accepted, WrongCode }

    private class Resolver(
        private val hints: List<MultiFactorInfo>,
        private val outcomes: ArrayDeque<Outcome>,
    ) : MultiFactorResolver() {
        override fun writeToParcel(
            dest: Parcel,
            flags: Int,
        ) = Unit

        override fun getHints(): List<MultiFactorInfo> = hints

        override fun getSession(): MultiFactorSession = error("not used")

        override fun getFirebaseAuth(): FirebaseAuth = error("not used")

        override fun resolveSignIn(assertion: MultiFactorAssertion): Task<AuthResult> =
            when (outcomes.removeFirst()) {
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

    private class Hint(
        private val factorId: String,
    ) : MultiFactorInfo() {
        override fun writeToParcel(
            dest: Parcel,
            flags: Int,
        ) = Unit

        override fun getEnrollmentTimestamp(): Long = 0L

        override fun getDisplayName(): String = "Authenticator"

        override fun getFactorId(): String = factorId

        override fun getUid(): String = "hint-uid"

        override fun toJson(): JSONObject = JSONObject()
    }

    private companion object {
        val CODE = checkNotNull(TotpCode.parse("123456"))
        const val PASSWORD = "correct horse battery"
    }
}
