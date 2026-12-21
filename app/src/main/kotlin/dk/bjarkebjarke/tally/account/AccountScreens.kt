package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dk.bjarkebjarke.tally.totp.TotpEnrolRoute
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import dk.bjarkebjarke.tally.totp.TotpTurnOffDialog
import dk.bjarkebjarke.tally.totp.TotpTurnOffViewModel
import dk.bjarkebjarke.tally.totp.TwoStepModels

/**
 * Account and Change password as the app hosts them (M1-22.3): a change, also one answered after Back, is told on
 * Account; once Account is on top (RESUMED, not drawn under a back swipe) the form is emptied unless a change runs.
 */
class AccountScreens(
    private val account: AccountViewModel,
    private val yourName: YourNameViewModel,
    private val deleteAccount: DeleteAccountViewModel,
    private val export: ExportViewModel,
    private val changePassword: ChangePasswordViewModel,
    twoStep: TwoStepModels,
) {
    private val totpEnrol = twoStep.enrol
    private val totpTurnOff = twoStep.turnOff

    @Composable
    internal fun Account(
        onBack: () -> Unit,
        onChangePassword: () -> Unit,
        onTurnOnTwoStep: () -> Unit,
        onGoToHousehold: () -> Unit,
    ) {
        val form = changePassword.uiState.collectAsStateWithLifecycle().value
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val onTop = lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
        SideEffect(form.changed, form.busy, onTop) {
            if (form.changed) changed()
            if (onTop) changePassword.closed()
        }
        val turnOff = totpTurnOff.uiState.collectAsStateWithLifecycle().value
        var confirming by rememberSaveable { mutableStateOf(false) }
        SideEffect(Unit) { totpTurnOff.opened() }
        SideEffect(turnOff.turnedOff, turnOff.expired) {
            if (turnOff.turnedOff) {
                totpTurnOff.turnedOffShown()
                confirming = false
                account.twoStepChanged(false)
            }
            if (turnOff.expired) {
                totpTurnOff.expiredShown()
                confirming = false
            }
        }
        AccountRoute(
            account,
            yourName,
            deleteAccount,
            export,
            onBack,
            onChangePassword,
            {
                // R1-01: the enrol model was built before a sign-in in this activity: it reads the account now.
                totpEnrol.opened()
                onTurnOnTwoStep()
            },
            onGoToHousehold,
            twoStepOn = turnOff.on,
            onTurnOffTwoStep = {
                // R1-02: the dialog opens clean, with nothing of an earlier attempt.
                totpTurnOff.opened()
                confirming = true
            },
        )
        if (confirming) {
            TotpTurnOffDialog(
                turnOff,
                onCancel = { confirming = false },
                onConfirm = totpTurnOff::turnOff,
                onSignInAgain = {
                    confirming = false
                    account.signOut()
                },
            )
        }
    }

    @Composable
    internal fun ChangePassword(onClose: () -> Unit) =
        ChangePasswordRoute(changePassword, onClose, {
            changed()
            onClose()
        })

    /**
     * Turning two-step verification on (M2-49.5.5): [onClose] on Back, once the factor is on (Account then says so) and
     * when nobody is signed in any more (the start then moves to sign-in and the stack with it). A missing recent
     * sign-in is answered with "sign out" (M2-49.5.3): back on Account, which asks its sign-out question if need be.
     */
    @Composable
    internal fun TotpEnrol(onClose: () -> Unit) =
        TotpEnrolRoute(
            totpEnrol,
            onClose,
            {
                account.twoStepChanged(true)
                totpTurnOff.opened()
                onClose()
            },
            onClose,
            onSignInAgain = {
                onClose()
                account.signOut()
            },
        )

    private fun changed() {
        changePassword.changedShown()
        account.passwordChanged()
    }
}
