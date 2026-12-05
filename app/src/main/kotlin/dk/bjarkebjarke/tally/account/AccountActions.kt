package dk.bjarkebjarke.tally.account

/** What the Account screen's controls do (wireframes 18, 39, 45, M1-22.3); onCrashReports gets the new choice. */
data class AccountActions(
    val onBack: () -> Unit,
    val onSignOut: () -> Unit,
    val onSignOutAnyway: () -> Unit,
    val onCancel: () -> Unit,
    val onFailureShown: () -> Unit,
    val onCrashReports: (Boolean) -> Unit,
    val onChangePassword: () -> Unit = {},
    val onPasswordChangedShown: () -> Unit = {},
)
