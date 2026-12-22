package dk.bjarkebjarke.tally.testing.android

/** M2-120: an account made through the Auth emulator's REST calls, for a test that starts signed out. */
object EmulatorAccounts {
    /** Signs [email] up with [password] and marks the email verified, as an administrator. Answers the uid. */
    fun signUpVerified(
        email: String,
        password: String,
    ): String = error("M2-120.3: not written, $email ${password.length}")
}
