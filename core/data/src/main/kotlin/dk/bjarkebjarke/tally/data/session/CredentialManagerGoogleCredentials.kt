package dk.bjarkebjarke.tally.data.session

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import dk.bjarkebjarke.tally.data.R
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select

/**
 * "Continue with Google" through Credential Manager's Sign in with Google button flow (checklist section 9): every
 * Google account on the phone, and a way to add one. That is Google's flow for a button the user taps. The bottom sheet
 * with the Google ID option, for automatic sign-in, first offers only the accounts that signed in to the app before,
 * and a sign-out does not take that permission back: after one person signs out, the next would see only that account.
 * The picker opens in the [foreground] activity: Credential Manager asks for an activity context, so its UI starts in
 * the app's task.
 * [webClientId] is the Firebase project's web client id (the companion's `webClientId` reads it); empty means Google
 * sign-in is not set up in Firebase, and then nothing is asked.
 */
class CredentialManagerGoogleCredentials(
    private val credentialManager: CredentialManager,
    private val foreground: ForegroundActivity,
    private val webClientId: String,
) : GoogleCredentials {
    override suspend fun idToken(): GoogleIdToken {
        val activity = foreground.current()
        if (activity == null || webClientId.isEmpty()) return GoogleIdToken.Failed
        val request = GetCredentialRequest(listOf(GetSignInWithGoogleOption.Builder(webClientId).build()))
        // A picker closed from outside never answers on Android 13 and below, and the button would stay busy.
        return coroutineScope {
            val closed = async(start = CoroutineStart.UNDISPATCHED) { foreground.closedOver() }
            val asked = async(start = CoroutineStart.UNDISPATCHED) { ask(activity, request) }
            val answer =
                select {
                    asked.onAwait { it }
                    closed.onAwait { GoogleIdToken.Cancelled }
                }
            closed.cancel()
            asked.cancel()
            answer
        }
    }

    private suspend fun ask(
        activity: Activity,
        request: GetCredentialRequest,
    ): GoogleIdToken =
        try {
            googleIdToken(credentialManager.getCredential(activity, request).credential)
        } catch (expected: NoCredentialException) {
            GoogleIdToken.NoAccount
        } catch (expected: GetCredentialCancellationException) {
            GoogleIdToken.Cancelled
        } catch (expected: GetCredentialException) {
            // No credential provider on the phone, a provider error or an interrupted request.
            GoogleIdToken.Failed
        }

    /** Both types carry a Google ID token: the Google ID library names a Sign in with Google subtype too. */
    private fun googleIdToken(credential: Credential): GoogleIdToken {
        if (credential.type !in GOOGLE_ID_TOKEN_TYPES) return GoogleIdToken.Failed
        return try {
            GoogleIdToken.Picked(GoogleIdTokenCredential.createFrom(credential.data).idToken)
        } catch (expected: GoogleIdTokenParsingException) {
            GoogleIdToken.Failed
        }
    }

    override suspend fun clearCredentialState() {
        try {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (expected: ClearCredentialException) {
            // No provider, or nothing to clear: the next sign-in shows the picker either way.
        }
    }

    companion object {
        private val GOOGLE_ID_TOKEN_TYPES =
            setOf(
                GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL,
                GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_SIWG_CREDENTIAL,
            )

        /**
         * The web client id from google-services.json: the Google Services plugin generates the app's own
         * `default_web_client_id`, which overrides this module's empty default. Only a google-services.json downloaded
         * after Google sign-in is enabled in Firebase has the web client, so the copies a release build reads (the
         * owner's app/google-services.json and the GitHub secret, docs/milestones/M1.md R1 step 5) must then be
         * replaced with that file. Until then this is empty and Google sign-in answers Failed.
         */
        fun webClientId(context: Context): String = context.getString(R.string.default_web_client_id)
    }
}

/** The activity the user sees, if any: Credential Manager shows the account picker in it (M1-66). */
fun interface ForegroundActivity {
    fun current(): Activity?

    /**
     * Returns when the activity has closed what was opened over it without waiting for its answer, as singleTask does
     * before it delivers a new intent. Only what happens after the call counts.
     */
    suspend fun closedOver(): Unit = awaitCancellation()
}
