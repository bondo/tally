package dk.bjarkebjarke.tally.data.session

import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseException
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthMultiFactorException
import com.google.firebase.auth.MultiFactorAssertion
import com.google.firebase.auth.MultiFactorInfo
import com.google.firebase.auth.MultiFactorResolver
import com.google.firebase.auth.MultiFactorSession
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-49.3.2 AUTH-09.3

/**
 * M2-49.3.2: a sign-in that Firebase stops for the second factor answers [PasswordAnswer.SecondFactorRequired] and
 * hands over the resolver; any other Firebase failure keeps its own answer. The exception is thrown by hand: the Auth
 * emulator does not exercise TOTP. On the phone, not the JVM: the exceptions need Android.
 */
@RunWith(AndroidJUnit4::class)
class SecondFactorAnswerTest {
    @Test
    fun aSecondFactorStopHandsOverItsResolver() =
        runBlocking {
            val resolver = NoResolver()
            var handed: MultiFactorResolver? = null

            val answer =
                answer(onSecondFactor = { handed = it }) {
                    throw FirebaseAuthMultiFactorException("ERROR_MFA_REQUIRED", "second factor", resolver)
                }

            assertEquals(PasswordAnswer.SecondFactorRequired, answer)
            assertSame(resolver, handed)
        }

    @Test
    fun anotherFailureKeepsItsAnswerAndHandsOverNothing() =
        runBlocking {
            var handed: MultiFactorResolver? = null

            val answer = answer(onSecondFactor = { handed = it }) { throw FirebaseException("internal") }

            assertEquals(PasswordAnswer.Failed, answer)
            assertEquals(null, handed)
        }

    /** A resolver that nothing calls: the test only checks that it is passed on. */
    private class NoResolver : MultiFactorResolver() {
        override fun writeToParcel(
            dest: Parcel,
            flags: Int,
        ) = Unit

        override fun getHints(): List<MultiFactorInfo> = emptyList()

        override fun getSession(): MultiFactorSession = error("not used")

        override fun getFirebaseAuth(): FirebaseAuth = error("not used")

        override fun resolveSignIn(assertion: MultiFactorAssertion): Task<AuthResult> = error("not used")
    }
}
