package dk.bjarkebjarke.tally.account

/**
 * What the Account screen's controls do (wireframes 18, 39, 45; [onTurnOnTwoStep] opens wireframe 29, M2-49.5.5);
 * onCrashReports gets the new choice.
 */
data class AccountActions(
    val onBack: () -> Unit,
    val onSignOut: () -> Unit,
    val onSignOutAnyway: () -> Unit,
    val onCancel: () -> Unit,
    val onFailureShown: () -> Unit,
    val onCrashReports: (Boolean) -> Unit,
    val onChangePassword: () -> Unit,
    val onPasswordChangedShown: () -> Unit,
    val onDeleteAccount: () -> Unit,
    val onTurnOnTwoStep: () -> Unit,
)
