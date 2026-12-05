package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Account and Change password as the app hosts them (M1-22.3): a change, also one answered after Back, is told on
 * Account; whenever Account shows, the form is emptied (the passwords leave memory) unless a change still runs.
 */
class AccountScreens(
    private val account: AccountViewModel,
    private val yourName: YourNameViewModel,
    private val changePassword: ChangePasswordViewModel,
) {
    @Composable
    internal fun Account(
        onBack: () -> Unit,
        onChangePassword: () -> Unit,
    ) {
        val form = changePassword.uiState.collectAsStateWithLifecycle().value
        LaunchedEffect(form.changed, form.busy) {
            if (form.changed) changed()
            changePassword.closed()
        }
        AccountRoute(account, yourName, onBack, onChangePassword)
    }

    @Composable
    internal fun ChangePassword(onClose: () -> Unit) =
        ChangePasswordRoute(changePassword, onClose, {
            changed()
            onClose()
        })

    private fun changed() {
        changePassword.changedShown()
        account.passwordChanged()
    }
}
