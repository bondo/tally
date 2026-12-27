package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

// trace: M1-14 AUTH-01.3 AUTH-01.6 AUTH-01.7

// trace: M2-134 AUTH-09.3
// trace: M2-373 AUTH-07.6

/** M1-14 (AUTH-01): "Continue with Google" with a fake Credential Manager wrapper and a fake Firebase. */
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

        test("an account that needs its second factor is answered as such, not as a failure") {
            val authentication = FakeAuthentication(googleResult = GoogleSignInResult.SecondFactorNeeded)
            googleSignIn(GoogleIdToken.Picked("token"), authentication)() shouldBe
                GoogleSignInResult.SecondFactorNeeded
        }

        test("Firebase refusing the token fails the sign-in") {
            val authentication = FakeAuthentication(googleResult = GoogleSignInResult.Failed)
            googleSignIn(GoogleIdToken.Picked("token"), authentication)() shouldBe GoogleSignInResult.Failed
        }

        test("AUTH-07.6: the pick is told before Firebase is asked, and only a pick") {
            val authentication = FakeAuthentication()
            var askedAtPick: List<String>? = null
            googleSignIn(GoogleIdToken.Picked("token"), authentication)(
                onPicked = { askedAtPick = authentication.googleIdTokens.toList() },
            )
            askedAtPick shouldBe emptyList()
            authentication.googleIdTokens shouldBe listOf("token")

            val none = listOf(GoogleIdToken.Cancelled, GoogleIdToken.NoAccount, GoogleIdToken.Failed)
            none.forEach { answer ->
                var picks = 0
                googleSignIn(answer)(onPicked = { picks++ })
                picks shouldBe 0
            }
            var picks = 0
            googleSignIn(GoogleIdToken.Picked("token"), online = false)(onPicked = { picks++ })
            picks shouldBe 0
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

        test("#405: while a copy a failed clear left cannot be deleted, sign-in fails and the picker stays shut") {
            val credentials = FakeGoogleCredentials()
            val authentication = FakeAuthentication()
            GoogleSignIn(FakeConnectivity(), credentials, authentication) { false }() shouldBe GoogleSignInResult.Failed
            credentials.steps + authentication.steps shouldBe emptyList()
        }

        test("the ID token stays out of toString") {
            GoogleIdToken.Picked("secret-token").toString() shouldBe "Picked(token=***)"
        }
    })
