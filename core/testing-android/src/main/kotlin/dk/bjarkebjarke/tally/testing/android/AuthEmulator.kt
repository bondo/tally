package dk.bjarkebjarke.tally.testing.android

import dk.bjarkebjarke.tally.testing.android.EmulatorRest.ADMIN
import dk.bjarkebjarke.tally.testing.android.EmulatorRest.AUTH_PORT
import dk.bjarkebjarke.tally.testing.android.EmulatorRest.HOST
import dk.bjarkebjarke.tally.testing.android.EmulatorRest.PROJECT_ID
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/** M2-50: the Auth emulator's REST calls (the Firestore ones are [EmulatorRest]'s). */
object AuthEmulator {
    private const val API_KEY = "fake-api-key"

    /**
     * Disables [uid]'s account, as an administrator would. The session on the phone lasts until Firebase next
     * refreshes its token, which the emulator then refuses (`USER_DISABLED`).
     */
    fun disableUser(uid: String) =
        send(
            "POST",
            adminAuth("accounts:update"),
            JSONObject().put("localId", uid).put("disableUser", true),
            "Disabling the user",
            authorization = ADMIN,
        )

    /** Turns email enumeration protection on (as in the real project, M1-O1, M1.md R1) or off (the default). */
    fun emailPrivacy(on: Boolean) {
        val url = URL("http://$HOST:$AUTH_PORT/emulator/v1/projects/$PROJECT_ID/config")
        val privacy = JSONObject().put("enableImprovedEmailPrivacy", on)
        send("PATCH", url, JSONObject().put("emailPrivacyConfig", privacy), "Setting email privacy")
    }

    /** The codes of the emails the Auth emulator "sent" to [email] (`VERIFY_EMAIL`, `PASSWORD_RESET`), oldest first. */
    fun oobCodes(
        email: String,
        requestType: String,
    ): List<String> {
        val url = URL("http://$HOST:$AUTH_PORT/emulator/v1/projects/$PROJECT_ID/oobCodes")
        val codes =
            JSONObject(send("GET", url, null, "Reading the sent emails")).optJSONArray("oobCodes") ?: JSONArray()
        return (0 until codes.length())
            .map { codes.getJSONObject(it) }
            .filter { it.getString("email") == email && it.getString("requestType") == requestType }
            .map { it.getString("oobCode") }
    }

    /** Opens the link of a verification email, as the user does in their mail app. */
    fun openVerificationLink(code: String) {
        send("POST", identityToolkit("accounts:update"), JSONObject().put("oobCode", code), "Verifying the email")
    }

    /** Sets [password] through the link of a reset email, as the user does on Firebase's action page. */
    fun resetPassword(
        code: String,
        password: String,
    ) {
        val body = JSONObject().put("oobCode", code).put("newPassword", password)
        send("POST", identityToolkit("accounts:resetPassword"), body, "Resetting the password")
    }

    /** The accounts with [email], as an administrator sees them (`localId`, `providerUserInfo`). */
    fun accounts(email: String): JSONArray = lookup(JSONObject().put("email", JSONArray().put(email)))

    /** Whether the Auth emulator still holds the account [uid], as an administrator sees it. */
    fun accountExists(uid: String): Boolean = lookup(JSONObject().put("localId", JSONArray().put(uid))).length() > 0

    private fun lookup(body: JSONObject): JSONArray {
        val answer = JSONObject(send("POST", adminAuth("accounts:lookup"), body, "Looking up the account", ADMIN))
        return answer.optJSONArray("users") ?: JSONArray()
    }

    internal fun adminAuth(method: String) =
        URL("http://$HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/projects/$PROJECT_ID/$method")

    internal fun identityToolkit(method: String) =
        URL("http://$HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/$method?key=$API_KEY")

    internal fun send(
        method: String,
        url: URL,
        body: JSONObject?,
        what: String,
        authorization: String? = null,
    ) = EmulatorRest.send(method, url, body, what, EmulatorRest.Caller("Auth", authorization))
}

/** Takes back that [uid]'s email is verified, as an administrator would: the next token says so (M2-342). */
fun AuthEmulator.unverifyEmail(uid: String) =
    send(
        "POST",
        adminAuth("accounts:update"),
        JSONObject().put("localId", uid).put("emailVerified", false),
        "Unverifying the email",
        authorization = "Bearer owner",
    )
