package dk.bjarkebjarke.tally.testing.android

import org.json.JSONObject

/** M2-120.3: an account made through the Auth emulator's REST calls, for a test that starts signed out. */
object EmulatorAccounts {
    /** Signs [email] up with [password] and marks the email verified, as an administrator. Answers the uid. */
    fun signUpVerified(
        email: String,
        password: String,
    ): String {
        val account = JSONObject().put("email", email).put("password", password).put("returnSecureToken", true)
        val signUp = AuthEmulator.identityToolkit("accounts:signUp")
        val uid = JSONObject(AuthEmulator.send("POST", signUp, account, "Signing up $email")).getString("localId")
        AuthEmulator.send(
            "POST",
            AuthEmulator.adminAuth("accounts:update"),
            JSONObject().put("localId", uid).put("emailVerified", true),
            "Verifying $email",
            EmulatorRest.ADMIN,
        )
        return uid
    }
}
