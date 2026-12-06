package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M1-32.3: Firebase's exceptions as [DeletionAnswer]s, with those the Auth emulator does not raise (it does not ask
 * for a recent sign-in, and has no network to lose). On the phone, not the JVM: the exceptions need Android.
 */
@RunWith(AndroidJUnit4::class)
class DeletionAnswerTest {
    @Test
    fun eachFailureHasItsAnswerAndOnlyTheRecentLoginIsRecentSignInRequired() {
        val answers =
            mapOf(
                FirebaseAuthRecentLoginRequiredException("ERROR_REQUIRES_RECENT_LOGIN", "old") to
                    DeletionAnswer.RecentSignInRequired,
                FirebaseAuthInvalidCredentialsException("ERROR_USER_MISMATCH", "other account") to
                    DeletionAnswer.Refused,
                FirebaseAuthException("ERROR_USER_MISMATCH", "other account") to DeletionAnswer.Refused,
                FirebaseNetworkException("offline") to DeletionAnswer.NoConnection,
                FirebaseTooManyRequestsException("slow down") to DeletionAnswer.TooManyAttempts,
                FirebaseAuthInvalidCredentialsException("ERROR_INVALID_CREDENTIAL", "expired") to DeletionAnswer.Failed,
                FirebaseAuthInvalidUserException("ERROR_USER_DISABLED", "disabled") to DeletionAnswer.Failed,
                FirebaseAuthException("ERROR_OPERATION_NOT_ALLOWED", "failed") to DeletionAnswer.Failed,
                FirebaseException("internal") to DeletionAnswer.Failed,
            )

        for ((failure, answer) in answers) assertEquals(failure.toString(), answer, deletionAnswer(failure))
    }
}
