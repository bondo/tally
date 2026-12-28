package dk.bjarkebjarke.tally.totp

import dk.bjarkebjarke.tally.data.session.FirebasePasswordAuthentication
import dk.bjarkebjarke.tally.data.session.FirebaseTotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-397 AUTH-09.3 AUTH-09.4

/**
 * M2-397: signing in with a code, a wrong code and turning two-step off, over the real Firebase Auth SDK
 * ([FakedAuthSdk]), through [FirebasePasswordAuthentication] and [FirebaseTotpMultiFactor] as the app has them.
 */
@RunWith(RobolectricTestRunner::class)
class TotpSignInSdkTest {
    @get:Rule
    val sdk = FakedAuthSdk()
    private lateinit var passwords: FirebasePasswordAuthentication
    private lateinit var totp: FirebaseTotpMultiFactor

    @Before
    fun setUp() {
        passwords = FirebasePasswordAuthentication(sdk.auth)
        totp = FirebaseTotpMultiFactor(sdk.auth)
        FakeIdentityToolkit.enrolled = true
    }

    @Test
    fun aPasswordAndTheRightCodeSignIn() {
        sdk.await { passwords.signIn(EMAIL, PASSWORD) } shouldBe PasswordAnswer.SecondFactorRequired
        sdk.auth.currentUser shouldBe null

        sdk.await { passwords.resolve(CODE) } shouldBe TotpAnswer.Done

        sdk.waitFor { sdk.auth.currentUser != null }
        FakeIdentityToolkit.signInSteps shouldBe listOf(SENT)
    }

    @Test
    fun aWrongCodeIsAnAnswerAndTheSameSignInTakesTheNextOne() {
        sdk.await { passwords.signIn(EMAIL, PASSWORD) } shouldBe PasswordAnswer.SecondFactorRequired
        FakeIdentityToolkit.signInError = "INVALID_CODE"

        sdk.await { passwords.resolve(CODE) } shouldBe TotpAnswer.WrongCode

        sdk.auth.currentUser shouldBe null
        FakeIdentityToolkit.signInError = null
        sdk.await { passwords.resolve(CODE) } shouldBe TotpAnswer.Done
        sdk.waitFor { sdk.auth.currentUser != null }
        FakeIdentityToolkit.signInSteps shouldBe listOf(SENT, SENT)
    }

    @Test
    fun tooManyCodesIsAnAnswer() {
        sdk.await { passwords.signIn(EMAIL, PASSWORD) } shouldBe PasswordAnswer.SecondFactorRequired
        FakeIdentityToolkit.signInError = "TOO_MANY_ATTEMPTS_TRY_LATER"

        sdk.await { passwords.resolve(CODE) } shouldBe TotpAnswer.TooManyAttempts

        sdk.auth.currentUser shouldBe null
    }

    @Test
    fun turningTwoStepOffRemovesTheFactor() {
        signInWithCode()
        sdk.await { totp.isEnrolled() } shouldBe true

        sdk.await { totp.unenroll() } shouldBe TotpAnswer.Done

        sdk.await { totp.isEnrolled() } shouldBe false
        FakeIdentityToolkit.withdrawn shouldBe listOf(FakeIdentityToolkit.FACTOR_ID)
        sdk.auth.signOut()
        sdk.await { passwords.signIn(EMAIL, PASSWORD) } shouldBe PasswordAnswer.Done
        FakeIdentityToolkit.signInSteps shouldBe listOf(SENT)
    }

    @Test
    fun aTurnOffThatNeedsARecentSignInIsAnAnswerAndTheFactorStays() {
        signInWithCode()
        FakeIdentityToolkit.withdrawError = "CREDENTIAL_TOO_OLD_LOGIN_AGAIN"

        sdk.await { totp.unenroll() } shouldBe TotpAnswer.RecentLoginRequired

        sdk.await { totp.isEnrolled() } shouldBe true
        FakeIdentityToolkit.withdrawn shouldBe listOf(FakeIdentityToolkit.FACTOR_ID)
    }

    private fun signInWithCode() {
        sdk.await { passwords.signIn(EMAIL, PASSWORD) } shouldBe PasswordAnswer.SecondFactorRequired
        sdk.await { passwords.resolve(CODE) } shouldBe TotpAnswer.Done
        sdk.waitFor { sdk.auth.currentUser != null }
    }

    private companion object {
        val CODE = requireNotNull(TotpCode.parse("123456"))

        /** The pending credential of the password step, the factor's id and the code, as the server gets them. */
        val SENT = Triple(FakeIdentityToolkit.PENDING, FakeIdentityToolkit.FACTOR_ID, "123456")
    }
}
