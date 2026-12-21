package dk.bjarkebjarke.tally.testing.android

import org.json.JSONObject
import java.net.URL

/** M2-120: an account made through the Auth emulator's REST calls, for a test that starts signed out. */
object EmulatorAccounts {
    private const val ROOT =
        "http://${EmulatorRest.HOST}:${EmulatorRest.AUTH_PORT}/identitytoolkit.googleapis.com/v1"

    /** Signs [email] up with [password] and marks the email verified, as an administrator. Answers the uid. */
    fun signUpVerified(
        email: String,
        password: String,
    ): String {
        val account = JSONObject().put("email", email).put("password", password).put("returnSecureToken", true)
        val answer = send("$ROOT/accounts:signUp?key=fake-api-key", account, "Signing up $email")
        val uid = JSONObject(answer).getString("localId")
        send(
            "$ROOT/projects/${EmulatorRest.PROJECT_ID}/accounts:update",
            JSONObject().put("localId", uid).put("emailVerified", true),
            "Verifying $email",
            EmulatorRest.ADMIN,
        )
        return uid
    }

    private fun send(
        url: String,
        body: JSONObject,
        what: String,
        authorization: String? = null,
    ) = EmulatorRest.send("POST", URL(url), body, what, EmulatorRest.Caller("Auth", authorization))
}
