package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.session.ChangePasswordResult
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordResetResult
import dk.bjarkebjarke.tally.domain.session.PasswordSignInResult
import dk.bjarkebjarke.tally.domain.session.SignUpResult
import dk.bjarkebjarke.tally.domain.session.VerificationResult
import dk.bjarkebjarke.tally.testing.android.AuthDropReport
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M1-121 AUTH-05.3 AUTH-05.4 AUTH-05.5 AUTH-05.6 AUTH-06.2 AUTH-07.2 AUTH-08.1 AUTH-10.1 AUTH-10.2
// trace: M1-121 AUTH-11.1
// trace: M1-130 AUTH-10.3
// trace: M2-49.5.6.1 AUTH-04.4
// trace: M2-368 AUTH-05.8 AUTH-06.8

/**
 * M1-121: email and password (M1.md, M1-15), and M1-129 the email-verified gate, against the Auth emulator with email
 * enumeration protection on, as in the real project (M1-O1). What these record about Firebase is checked once in the
 * real project before the app relies on it: MO-O3 the password cases, MO-O4 those with Google (M1-130).
 */
@RunWith(AndroidJUnit4::class)
class PasswordEmulatorTest {
    private lateinit var auth: FirebaseAuth
    private lateinit var password: FirebasePasswordAuthentication
    private lateinit var account: PasswordAccount

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        auth =
            FirebaseAuth.getInstance(FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext))
        auth.signOut()
        password = FirebasePasswordAuthentication(auth)
        account =
            PasswordAccount(connectivity = { true }, authentication = password, clearFirst = { true }, nowMs = { 0L })
        AuthEmulator.emailPrivacy(on = true)
    }

    @After
    fun tearDown() {
        if (::auth.isInitialized) auth.signOut()
        AuthEmulator.emailPrivacy(on = false) // the emulator's default, which the other tests expect
    }

    @Test
    fun aNewEmailSignsUpSignedInUnverifiedWithOneVerificationEmail() =
        emulatorTest {
            val email = email("new")

            assertEquals(SignUpResult.CheckYourEmail, account.createAccount(" $email ", PASSWORD) {})

            assertEquals(email, auth.currentUser?.email)
            assertEquals(false, emailVerifiedClaim())
            assertEquals(1, AuthEmulator.oobCodes(email, VERIFY).size)
        }

    // trace: M2-180.2

    /** The sign-in forms empty themselves on this signal, whichever way the session was signed in (ADR 0005). */
    @Test
    fun aSignUpAndALaterSignInBothTurnTheSessionSignedIn() =
        emulatorTest {
            val session = FirebaseAuthentication(auth)
            val email = email("signal")
            assertFalse(session.signedIn().first())

            assertEquals(SignUpResult.CheckYourEmail, account.createAccount(email, PASSWORD) {})
            assertTrue(session.signedIn().first())

            auth.signOut()
            assertFalse(session.signedIn().first())
            assertEquals(PasswordSignInResult.SignedIn, account.signIn(email, PASSWORD))
            assertTrue(session.signedIn().first())
        }

    /** R3-01, AUTH-10: the same answer as a new email, and no second account, no session and no email. */
    @Test
    fun anEmailWithAPasswordOrOnlyGoogleSignsUpNobodyAndSendsNothing() =
        emulatorTest {
            val withPassword = email("password")
            auth.createUserWithEmailAndPassword(withPassword, PASSWORD).await()
            val onlyGoogle = email("google")
            signInWithGoogle(onlyGoogle)

            for (email in listOf(withPassword, onlyGoogle)) {
                val before = AuthEmulator.accounts(email).getJSONObject(0).getString("localId")
                auth.signOut()

                assertEquals(PasswordAnswer.EmailInUse, password.createUser(email, OTHER_PASSWORD))
                assertEquals(SignUpResult.CheckYourEmail, account.createAccount(email, OTHER_PASSWORD) {})

                assertNull(auth.currentUser)
                val accounts = AuthEmulator.accounts(email)
                assertEquals(
                    listOf(before),
                    List(accounts.length()) { accounts.getJSONObject(it).getString("localId") },
                )
                assertEquals(emptyList<String>(), AuthEmulator.oobCodes(email, VERIFY))
            }
        }

    /**
     * AUTH-05.8: the answer of the first sign-up was lost, so the account is there and no email went out. Create
     * account again with the same password signs in to it and sends the one email.
     */
    @Test
    fun aSignUpWhoseAnswerWasLostSignsInAndSendsOneEmail() =
        emulatorTest {
            val email = email("lost")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            val uid = checkNotNull(auth.currentUser).uid
            auth.signOut()

            assertEquals(SignUpResult.CheckYourEmail, account.createAccount(email, PASSWORD) {})

            assertEquals(uid, auth.currentUser?.uid)
            assertEquals(1, AuthEmulator.oobCodes(email, VERIFY).size)
        }

    /** AUTH-05.8: sign out and create again signs in; an email goes out only while the account is not verified. */
    @Test
    fun creatingAgainAfterASignOutSignsInAndAVerifiedAccountGetsNoEmail() =
        emulatorTest {
            val email = email("again")
            assertEquals(SignUpResult.CheckYourEmail, account.createAccount(email, PASSWORD) {})
            val uid = checkNotNull(auth.currentUser).uid
            auth.signOut()

            assertEquals(SignUpResult.CheckYourEmail, account.createAccount(email, PASSWORD) {})
            assertEquals(uid, auth.currentUser?.uid)
            assertEquals(2, AuthEmulator.oobCodes(email, VERIFY).size)

            AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, VERIFY).last())
            // The emulator drops the code of an opened link: one is left, and a third email would add one.
            val unopened = AuthEmulator.oobCodes(email, VERIFY)
            assertEquals(1, unopened.size)
            auth.signOut()
            assertEquals(SignUpResult.SignedIn, account.createAccount(email, PASSWORD) {})
            assertEquals(uid, auth.currentUser?.uid)
            assertEquals(unopened, AuthEmulator.oobCodes(email, VERIFY))
        }

    /** OQ-34(c), AUTH-10: one `INVALID_LOGIN_CREDENTIALS` whatever is wrong; a disabled account answers the same
     * from [PasswordAccount] (#599: [PasswordAnswer.AccountUnavailable] below it). */
    @Test
    fun aWrongPasswordAnUnknownEmailOnlyGoogleAndADisabledAccountAreOneRefusal() =
        emulatorTest {
            val withPassword = email("refused")
            auth.createUserWithEmailAndPassword(withPassword, PASSWORD).await()
            val onlyGoogle = email("google")
            signInWithGoogle(onlyGoogle)
            val disabled = email("disabled")
            auth.createUserWithEmailAndPassword(disabled, PASSWORD).await()
            AuthEmulator.disableUser(checkNotNull(auth.currentUser).uid)
            auth.signOut()
            val tries =
                listOf(
                    Triple(withPassword, OTHER_PASSWORD, PasswordAnswer.Refused),
                    Triple(email("unknown"), PASSWORD, PasswordAnswer.Refused),
                    Triple(onlyGoogle, PASSWORD, PasswordAnswer.Refused),
                    Triple(disabled, PASSWORD, PasswordAnswer.AccountUnavailable),
                )

            for ((email, tried, answer) in tries) {
                assertEquals(email, answer, password.signIn(email, tried))
                assertEquals(email, PasswordSignInResult.WrongEmailOrPassword, account.signIn(email, tried))
                assertNull(auth.currentUser)
            }
            assertEquals(PasswordSignInResult.SignedIn, account.signIn(withPassword, PASSWORD))
            assertEquals(withPassword, auth.currentUser?.email)
        }

    /** AUTH-05: what the emulator refuses before any account check; [PasswordAccount] checks both first. */
    @Test
    fun aMalformedEmailAndAShortPasswordAreFieldErrors() =
        emulatorTest {
            assertEquals(PasswordAnswer.InvalidEmail, password.createUser("not-an-email", PASSWORD))
            assertEquals(PasswordAnswer.WeakPassword, password.createUser(email("weak"), "abc"))
            assertNull(auth.currentUser)
        }

    /** Without enumeration protection Firebase names what is wrong; the answers stay the same (AUTH-10). */
    @Test
    fun withoutEnumerationProtectionTheRefusalsAndTheResetAnswerTheSame() =
        emulatorTest {
            AuthEmulator.emailPrivacy(on = false)
            val email = email("plain")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            auth.signOut()
            val unknown = email("unknown")

            assertEquals(PasswordAnswer.Refused, password.signIn(email, OTHER_PASSWORD))
            assertEquals(PasswordAnswer.AccountUnavailable, password.signIn(unknown, PASSWORD))
            assertEquals(PasswordAnswer.AccountUnavailable, password.sendPasswordReset(unknown))
            assertEquals(PasswordResetResult.SentIfAccountExists, account.resetPassword(unknown))
        }

    /** AUTH-08, AUTH-10: the same answer for every email; only an email with an account gets one. */
    @Test
    fun aResetAnswersTheSameAndSendsOnlyToAnAccount() =
        emulatorTest {
            val withPassword = email("reset")
            auth.createUserWithEmailAndPassword(withPassword, PASSWORD).await()
            auth.signOut()
            val onlyGoogle = email("google")
            signInWithGoogle(onlyGoogle)
            auth.signOut()
            val unknown = email("unknown")

            for (email in listOf(withPassword, onlyGoogle, unknown)) {
                assertEquals(PasswordAnswer.Done, password.sendPasswordReset(email))
                assertEquals(PasswordResetResult.SentIfAccountExists, account.resetPassword(email))
            }

            assertEquals(2, AuthEmulator.oobCodes(withPassword, RESET).size)
            assertEquals(2, AuthEmulator.oobCodes(onlyGoogle, RESET).size) // OQ-34(b): its link is the next test
            assertEquals(emptyList<String>(), AuthEmulator.oobCodes(unknown, RESET))
        }

    /**
     * OQ-34(b), the reverse case (M1-130): a reset for an email with only Google. Recorded on the Auth emulator
     * (firebase-tools 15.36.0): the email goes out; its link gives the same account (same uid, no data lost) a
     * password and removes Google from it; the next Google sign-in adds Google back to that account.
     */
    @Test
    fun aResetForOnlyGoogleGivesTheSameAccountAPassword() =
        emulatorTest {
            val email = email("google")
            val uid = signInWithGoogle(email)
            auth.signOut()

            assertEquals(PasswordResetResult.SentIfAccountExists, account.resetPassword(email))
            AuthEmulator.resetPassword(AuthEmulator.oobCodes(email, RESET).single(), OTHER_PASSWORD)

            assertEquals(PasswordSignInResult.SignedIn, account.signIn(email, OTHER_PASSWORD))
            assertEquals(uid, auth.currentUser?.uid)
            assertEquals(listOf("password"), providers(email))
            auth.signOut()
            assertEquals(uid, signInWithGoogle(email))
            assertEquals(setOf("password", GoogleAuthProvider.PROVIDER_ID), providers(email).toSet())
        }

    /**
     * M1-130, M1.md docs check 3, wireframe 44: a Google account whose email has a password account and that Firebase
     * does not trust for the email (any but `@gmail.com`) fails, nobody is signed in and the account keeps only its
     * password. The emulator trusts no provider by domain: a Google token with `email_verified` false stands in for it.
     */
    @Test
    fun aGoogleAccountWhoseEmailHasAPasswordAccountIsTheCollision() =
        emulatorTest {
            val email = email("collision")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            val uid = checkNotNull(auth.currentUser).uid
            auth.signOut()

            assertEquals(
                GoogleSignInResult.EmailHasPasswordAccount,
                FirebaseAuthentication(auth).signInWithGoogle(googleIdToken(email, verified = false)),
            )

            assertNull(auth.currentUser)
            val accounts = AuthEmulator.accounts(email)
            assertEquals(1, accounts.length())
            assertEquals(uid, accounts.getJSONObject(0).getString("localId"))
            assertEquals(listOf("password"), providers(email))
        }

    /**
     * AUTH-06 and the M1-62 gate (M1-129): Continue answers not verified until the link is opened, then verified with a
     * new ID token whose `email_verified` claim is true at once: the token Firestore sends to the rules. The gate
     * follows that claim: closed until Continue renews the token, then open, and closed again once signed out.
     */
    @Test
    fun theGateOpensWhenContinueFindsTheLinkOpened() =
        emulatorTest {
            val email = email("verify")
            val gate = Channel<Boolean>(Channel.UNLIMITED)
            val watching = launch { password.verified().collect { gate.send(it) } }
            assertFalse(gate.receive())
            assertEquals(SignUpResult.CheckYourEmail, account.createAccount(email, PASSWORD) {})

            assertEquals(VerificationResult.NotVerifiedYet, account.checkVerified())
            AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, VERIFY).single())
            assertEquals(false, emailVerifiedClaim()) // the link alone changes nothing on the phone
            assertNull(gate.tryReceive().getOrNull())

            assertEquals(VerificationResult.Verified, account.checkVerified())
            assertTrue(gate.receive())
            assertEquals(true, emailVerifiedClaim())
            auth.signOut() // with nobody signed in, the gate is closed and nothing is sent or checked
            assertFalse(gate.receive())
            watching.cancel()
            assertEquals(PasswordAnswer.NotSignedIn, password.reloadEmailVerified())
            assertEquals(PasswordAnswer.NotSignedIn, password.sendEmailVerification())
        }

    /** M1-129: Google vouches for its email, so its token passes the gate at once; with nobody signed in, closed. */
    @Test
    fun aGoogleAccountPassesTheGateAndNobodySignedInDoesNot() =
        emulatorTest {
            val gate = Channel<Boolean>(Channel.UNLIMITED)
            val watching = launch { password.verified().collect { gate.send(it) } }
            assertFalse(gate.receive())

            signInWithGoogle(email("google"))
            assertTrue(gate.receive())
            assertEquals(PasswordAnswer.Done, password.reloadEmailVerified())
            auth.signOut()
            assertFalse(gate.receive())
            watching.cancel()
        }

    /** AUTH-11: after signing in again, the same account signs in with the new password and no longer with the old. */
    @Test
    fun aChangedPasswordSignsInAndTheOldOneNoLongerDoes() =
        emulatorTest {
            val email = email("change")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            val uid = checkNotNull(auth.currentUser).uid
            assertTrue(FirebaseAuthentication(auth).current().hasPassword)

            assertEquals(ChangePasswordResult.Changed, account.changePassword(PASSWORD, OTHER_PASSWORD))

            assertEquals(uid, auth.currentUser?.uid) // still signed in on this phone
            auth.signOut()
            assertEquals(PasswordSignInResult.WrongEmailOrPassword, account.signIn(email, PASSWORD))
            assertEquals(PasswordSignInResult.SignedIn, account.signIn(email, OTHER_PASSWORD))
            assertEquals(uid, auth.currentUser?.uid)
        }

    /**
     * M2-49.5.6.1 (AUTH-04.4): once a code step accepted the code the new password is set without the current one;
     * the emulator does not exercise TOTP itself (owner decision 7626168106 on #808), so the signed-in user here has no
     * factor, which is the same call.
     */
    @Test
    fun aPasswordSetAfterACodeReplacesTheOldOneAndKeepsTheSession() =
        emulatorTest {
            val email = email("after-code")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            val uid = checkNotNull(auth.currentUser?.uid)

            assertEquals(ChangePasswordResult.Changed, account.changePasswordAfterCode(OTHER_PASSWORD))

            assertEquals(uid, auth.currentUser?.uid)
            auth.signOut()
            assertEquals(PasswordSignInResult.WrongEmailOrPassword, account.signIn(email, PASSWORD))
            assertEquals(PasswordSignInResult.SignedIn, account.signIn(email, OTHER_PASSWORD))
        }

    /** M2-49.5.6.1 (AUTH-04.4): a new password that is too short is refused before any write; the old one works. */
    @Test
    fun aTooShortPasswordAfterACodeChangesNothing() =
        emulatorTest {
            val email = email("after-code-short")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()

            assertEquals(ChangePasswordResult.PasswordTooShort, account.changePasswordAfterCode("too short"))

            auth.signOut()
            assertEquals(PasswordSignInResult.SignedIn, account.signIn(email, PASSWORD))
        }

    /** M2-49.5.6.1 (AUTH-04.4): nobody signed in (nothing waits for a code): nothing is set, the answer is Failed. */
    @Test
    fun aPasswordSetAfterACodeWithNobodySignedInSetsNothing() =
        emulatorTest {
            assertEquals(ChangePasswordResult.Failed, account.changePasswordAfterCode(OTHER_PASSWORD))
            assertNull(auth.currentUser)
        }

    /** AUTH-11, M1.md: a wrong current password is refused before any write, so the old password still works. */
    @Test
    fun aWrongCurrentPasswordChangesNothing() =
        emulatorTest {
            val email = email("wrong")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            val uid = checkNotNull(auth.currentUser).uid

            assertEquals(PasswordAnswer.Refused, password.reauthenticate(OTHER_PASSWORD))
            assertEquals(ChangePasswordResult.WrongPassword, account.changePassword(OTHER_PASSWORD, THIRD_PASSWORD))

            assertEquals(uid, auth.currentUser?.uid)
            auth.signOut()
            assertEquals(PasswordSignInResult.WrongEmailOrPassword, account.signIn(email, THIRD_PASSWORD))
            assertEquals(PasswordSignInResult.SignedIn, account.signIn(email, PASSWORD))
        }

    /** Wireframe 18: a Google-only account has no password to change; with nobody signed in there is no account. */
    @Test
    fun onlyGoogleAndNobodySignedInHaveNoPasswordToChange() =
        emulatorTest {
            signInWithGoogle(email("google"))
            assertFalse(FirebaseAuthentication(auth).current().hasPassword)
            assertEquals(PasswordAnswer.Refused, password.reauthenticate(PASSWORD))

            auth.signOut()
            assertFalse(FirebaseAuthentication(auth).current().hasPassword)
            assertEquals(PasswordAnswer.NotSignedIn, password.reauthenticate(PASSWORD))
            assertEquals(PasswordAnswer.NotSignedIn, password.updatePassword(OTHER_PASSWORD))
        }

    private suspend fun signInWithGoogle(email: String): String {
        auth.signInWithCredential(GoogleAuthProvider.getCredential(googleIdToken(email), null)).await()
        return checkNotNull(auth.currentUser).uid
    }

    private fun providers(email: String): List<String> {
        val infos = AuthEmulator.accounts(email).getJSONObject(0).getJSONArray("providerUserInfo")
        return List(infos.length()) { infos.getJSONObject(it).getString("providerId") }
    }

    private suspend fun emailVerifiedClaim() =
        checkNotNull(auth.currentUser)
            .getIdToken(false)
            .await()
            .claims["email_verified"]

    private fun email(kind: String) = "$kind-${UUID.randomUUID()}@example.com"

    /** The Auth emulator takes strict JSON claims as a fake Google ID token; `sub` is the Google account id. */
    private fun googleIdToken(
        email: String,
        verified: Boolean = true,
    ) = JSONObject()
        .put("sub", "google-$email")
        .put("email", email)
        .put("email_verified", verified)
        .toString()

    private fun emulatorTest(block: suspend CoroutineScope.() -> Unit) {
        AuthDropReport.SHARED.around { runBlocking { withTimeout(TEST_TIMEOUT_MS, block) } }
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val PASSWORD = "correct horse battery"
        const val OTHER_PASSWORD = "another horse battery"
        const val THIRD_PASSWORD = "a third horse battery"
        const val VERIFY = "VERIFY_EMAIL"
        const val RESET = "PASSWORD_RESET"
    }
}
