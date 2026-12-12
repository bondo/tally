package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-49.2 AUTH-09.2

/**
 * M2-49.2: Firebase's exceptions as TOTP answers, with the refused enrollment (owner decision 7626168106 on #808; the
 * Auth emulator does not exercise TOTP, so it is faked here). On the phone, not the JVM: the exceptions need Android.
 */
@RunWith(AndroidJUnit4::class)
class TotpAnswerTest {
    @Test
    fun eachFailureHasItsAnswer() {
        val answers =
            mapOf(
                auth("ERROR_OPERATION_NOT_ALLOWED") to TotpAnswer.EnrollmentRefused,
                FirebaseAuthRecentLoginRequiredException("ERROR_REQUIRES_RECENT_LOGIN", "old") to
                    TotpAnswer.RecentLoginRequired,
                FirebaseAuthInvalidCredentialsException("ERROR_INVALID_VERIFICATION_CODE", "wrong") to
                    TotpAnswer.WrongCode,
                FirebaseNetworkException("offline") to TotpAnswer.NoConnection,
                FirebaseTooManyRequestsException("slow down") to TotpAnswer.TooManyAttempts,
                auth("ERROR_INTERNAL_ERROR") to TotpAnswer.Failed,
                FirebaseException("internal") to TotpAnswer.Failed,
            )

        for ((failure, answer) in answers) assertEquals(failure.toString(), answer, totpAnswer(failure))
    }

    private fun auth(code: String) = FirebaseAuthException(code, "failed")
}
