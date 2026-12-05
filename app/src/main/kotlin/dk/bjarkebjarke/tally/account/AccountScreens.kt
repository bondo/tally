package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.Composable

/**
 * Account and its Change password screen as the app hosts them (M1-22.3, AUTH-11): the row opens an empty form (what
 * was typed before a Back is gone), and a changed password leaves the screen for Account, which says "Password
 * changed". The navigation itself is TallyApp's.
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
    ) = AccountRoute(account, yourName, onBack, {
        changePassword.opened()
        onChangePassword()
    })

    @Composable
    internal fun ChangePassword(onClose: () -> Unit) =
        ChangePasswordRoute(changePassword, onClose, {
            account.passwordChanged()
            onClose()
        })
}
