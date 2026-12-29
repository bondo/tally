package dk.bjarkebjarke.tally.data.session

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.ClearCredentialUnknownException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-398.1

/**
 * docs/OUTSIDE-CALLS.md, Google sign-in (docs/TESTING.md section 12): the Credential Manager calls that need no Google
 * account succeed with the real library. The account picker needs one, and is the owner's to try.
 */
@RunWith(AndroidJUnit4::class)
class CredentialManagerEmulatorTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun creatingTheCredentialManagerSucceeds() {
        assertNotNull(CredentialManager.create(context))
    }

    @Test
    fun theSignOutClearOfTheCredentialStateSucceeds() {
        val manager = RecordedClears(CredentialManager.create(context))

        signOutClear(manager)

        assertEquals(listOf(Result.success(Unit)), manager.clears)
    }

    /** The adapter swallows a refused clear, so the success above has to be read at the library's own answer. */
    @Test
    fun aRefusedClearTheAdapterSwallowsIsStillRecordedAsAFailure() {
        val refused = ClearCredentialUnknownException()
        val refusing =
            object : CredentialManager by CredentialManager.create(context) {
                override suspend fun clearCredentialState(request: ClearCredentialStateRequest): Unit = throw refused
            }
        val manager = RecordedClears(refusing)

        signOutClear(manager)

        assertEquals(listOf(Result.failure<Unit>(refused)), manager.clears)
    }

    private fun signOutClear(manager: CredentialManager) =
        runBlocking {
            withTimeout(TIMEOUT_MS) {
                CredentialManagerGoogleCredentials(manager, { null }, webClientId = "").clearCredentialState()
            }
        }

    /** Passes each clear on to [real] and keeps how it ended. */
    private class RecordedClears(
        private val real: CredentialManager,
    ) : CredentialManager by real {
        val clears = mutableListOf<Result<Unit>>()

        override suspend fun clearCredentialState(request: ClearCredentialStateRequest) {
            val answer = runCatching { real.clearCredentialState(request) }
            clears += answer
            answer.getOrThrow()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 60_000L
    }
}
