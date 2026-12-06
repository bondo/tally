package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** M1-14 (AUTH-01): "Continue with Google" with a fake Credential Manager wrapper and a fake Firebase. */
@OptIn(ExperimentalCoroutinesApi::class)
class GoogleSignInTest :
    FunSpec({
        fun googleSignIn(
            answer: GoogleIdToken,
            authentication: FakeAuthentication = FakeAuthentication(),
            online: Boolean = true,
        ) = GoogleSignIn(FakeConnectivity(online), FakeGoogleCredentials(answer), authentication, NothingToClear)

        test("the picked account's ID token goes to Firebase unchanged") {
            checkAll(Arb.string(1..200)) { token ->
                val authentication = FakeAuthentication()
                googleSignIn(GoogleIdToken.Picked(token), authentication)() shouldBe GoogleSignInResult.SignedIn
                authentication.googleIdTokens shouldBe listOf(token)
            }
        }

        test("Firebase refusing the token fails the sign-in") {
            val authentication = FakeAuthentication(googleResult = GoogleSignInResult.Failed)
            googleSignIn(GoogleIdToken.Picked("token"), authentication)() shouldBe GoogleSignInResult.Failed
        }

        test("cancel, no account or a failed picker: Firebase is never asked") {
            mapOf(
                GoogleIdToken.Cancelled to GoogleSignInResult.Cancelled,
                GoogleIdToken.NoAccount to GoogleSignInResult.NoAccount,
                GoogleIdToken.Failed to GoogleSignInResult.Failed,
            ).forEach { (answer, result) ->
                val authentication = FakeAuthentication()
                googleSignIn(answer, authentication)() shouldBe result
                authentication.steps shouldBe emptyList()
            }
        }

        test("offline: needs a connection and the picker is not shown") {
            val credentials = FakeGoogleCredentials()
            val authentication = FakeAuthentication()
            GoogleSignIn(FakeConnectivity(online = false), credentials, authentication, NothingToClear)() shouldBe
                GoogleSignInResult.NeedsConnection
            credentials.steps shouldBe emptyList()
            authentication.steps shouldBe emptyList()
        }

        test("#405: after a failed signed-out clear, sign-in clears first and fails while that fails again") {
            runTest {
                val steps = mutableListOf<String>()
                val copy = FakeLocalUserData(clearFails = true, steps = steps)
                val cleanup = SignedOutCleanup(FakeSessionState(signedIn = false), copy, backgroundScope)
                cleanup.start()
                runCurrent() // Firebase signed out by itself, and the clear failed
                val credentials = FakeGoogleCredentials(steps = steps)
                val signIn = GoogleSignIn(FakeConnectivity(), credentials, FakeAuthentication(steps = steps), cleanup)
                val cleared = listOf("clear", "cleared")
                signIn() shouldBe GoogleSignInResult.Failed
                steps shouldBe cleared + cleared // the picker never opened
                copy.clearFails = false
                signIn() shouldBe GoogleSignInResult.SignedIn
                signIn() shouldBe GoogleSignInResult.SignedIn // no clear failed since the last one: none
                steps shouldBe
                    cleared + cleared + cleared + listOf("idToken", "signInWithGoogle", "idToken", "signInWithGoogle")
            }
        }

        test("the ID token stays out of toString") {
            GoogleIdToken.Picked("secret-token").toString() shouldBe "Picked(token=***)"
        }
    })
