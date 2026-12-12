package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-130 AUTH-10.3

/**
 * M1-130: only Firebase's "account exists with a different credential" is the collision; every other failure after a
 * Google sign-in, other collisions included, is [GoogleSignInResult.Failed]. On the phone: the exceptions need Android.
 */
@RunWith(AndroidJUnit4::class)
class GoogleAnswerTest {
    @Test
    fun onlyTheDifferentCredentialCollisionIsEmailHasPasswordAccount() {
        val answers =
            mapOf(
                collision(DIFFERENT_CREDENTIAL) to GoogleSignInResult.EmailHasPasswordAccount,
                collision("ERROR_CREDENTIAL_ALREADY_IN_USE") to GoogleSignInResult.Failed,
                collision("ERROR_EMAIL_ALREADY_IN_USE") to GoogleSignInResult.Failed,
                invalid("ERROR_INVALID_CREDENTIAL") to GoogleSignInResult.Failed,
                FirebaseNetworkException("offline") to GoogleSignInResult.Failed,
                FirebaseException("internal") to GoogleSignInResult.Failed,
            )

        for ((failure, answer) in answers) assertEquals(failure.toString(), answer, googleAnswer(failure))
    }

    private fun collision(code: String) = FirebaseAuthUserCollisionException(code, "collision")

    private fun invalid(code: String) = FirebaseAuthInvalidCredentialsException(code, "refused")

    private companion object {
        const val DIFFERENT_CREDENTIAL = "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL"
    }
}
