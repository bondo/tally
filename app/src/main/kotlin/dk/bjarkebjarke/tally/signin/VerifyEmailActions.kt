package dk.bjarkebjarke.tally.signin

/** What the three buttons do, and the snackbar being shown (it is then spent). */
data class VerifyEmailActions(
    val onContinue: () -> Unit,
    val onSendAgain: () -> Unit,
    val onSignOut: () -> Unit,
    val onMessageShown: () -> Unit,
)

/** Buttons that do nothing, for previews and for the root's default screen. */
val NoVerifyEmailActions = VerifyEmailActions({}, {}, {}, {})
