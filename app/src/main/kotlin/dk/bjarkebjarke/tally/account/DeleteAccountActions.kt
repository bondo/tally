package dk.bjarkebjarke.tally.account

/** What the Delete account dialogs' controls do (wireframes 19 and 38, the password prompt). */
data class DeleteAccountActions(
    val onCancel: () -> Unit,
    val onConfirm: () -> Unit,
    val onPassword: (String) -> Unit,
    val onSubmit: () -> Unit,
    val onTogglePassword: () -> Unit,
    val onGoToHousehold: () -> Unit,
)
