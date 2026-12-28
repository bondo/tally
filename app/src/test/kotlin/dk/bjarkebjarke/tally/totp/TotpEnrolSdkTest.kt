package dk.bjarkebjarke.tally.totp

import dk.bjarkebjarke.tally.data.session.FirebaseTotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-395 AUTH-09.2

/**
 * M2-395 (issue 1819): [FirebaseTotpMultiFactor]'s enrollment over the real Firebase Auth SDK ([FakedAuthSdk]).
 */
@RunWith(RobolectricTestRunner::class)
class TotpEnrolSdkTest {
    @get:Rule
    val sdk = FakedAuthSdk()
    private lateinit var totp: FirebaseTotpMultiFactor

    @Before
    fun setUp() {
        totp = FirebaseTotpMultiFactor(sdk.auth)
        sdk.await { sdk.auth.signInWithEmailAndPassword(EMAIL, PASSWORD) }
        sdk.waitFor { sdk.auth.currentUser != null }
    }

    @Test
    fun aCorrectCodeTurnsTheFactorOn() {
        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done

        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Done

        sdk.await { totp.isEnrolled() } shouldBe true
        FakeIdentityToolkit.finalized shouldBe listOf(SENT)
    }

    @Test
    fun aWrongCodeIsAnAnswerAndTheSameKeyTakesTheNextOne() {
        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalizeError = "INVALID_CODE"

        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.WrongCode

        FakeIdentityToolkit.finalizeError = null
        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalized shouldBe listOf(SENT, SENT)
    }

    @Test
    fun aRefusedFinishIsAnAnswer() {
        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Done
        FakeIdentityToolkit.finalizeError = "SESSION_EXPIRED"

        sdk.await { totp.finishEnrollment(CODE) } shouldBe TotpAnswer.Failed

        sdk.await { totp.isEnrolled() } shouldBe false
    }

    @Test
    fun aKeyAnswerWithAPartMissingIsFailedNotThrown() {
        FakeIdentityToolkit.leftOut = "sessionInfo"

        sdk.await { totp.startEnrollment().answer } shouldBe TotpAnswer.Failed
    }

    private companion object {
        val CODE = requireNotNull(TotpCode.parse("123456"))

        /** The factor's name, the key's session and the code, as the server gets them. */
        val SENT = Triple("Authenticator app", "session", "123456")
    }
}
