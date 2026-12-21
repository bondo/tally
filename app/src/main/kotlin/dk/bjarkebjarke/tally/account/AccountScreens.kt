package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dk.bjarkebjarke.tally.secondfactor.SecondFactorHost
import dk.bjarkebjarke.tally.secondfactor.SecondFactorRoute
import dk.bjarkebjarke.tally.secondfactor.SecondFactorStep
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
import dk.bjarkebjarke.tally.totp.TotpEnrolRoute
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel

/** The two-step view models the account screens share (M2-49.5.6.1): turning it on, and the code screen. */
class TwoStepModels(
    val totpEnrol: TotpEnrolViewModel,
    val code: SecondFactorViewModel,
)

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
    private val twoStep: TwoStepModels,
) {
    /** The code screen (AUTH-04.4, wireframe 31) as Change password and Delete account host it. */
    private val codeStep: SecondFactorStep = { onBack, onDone, onStartAgain ->
        SecondFactorRoute(twoStep.code, onBack, onDone, onStartAgain)
    }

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
        val deleting = deleteAccount.uiState.collectAsStateWithLifecycle().value
        // The password prompt of Delete account answers that a code is needed: the code screen shows over Account.
        SecondFactorHost(
            deleting.secondFactorNeeded,
            { shown(deleteAccount::secondFactorShown) },
            deleteAccount::secondFactorDone,
            deleteAccount::secondFactorExpired,
            codeStep,
        ) {
            AccountRoute(
                account,
                yourName,
                deleteAccount,
                export,
                onBack,
                onChangePassword,
                {
                    // R1-01: the enrol model was built before a sign-in in this activity: it reads the account now.
                    twoStep.totpEnrol.opened()
                    onTurnOnTwoStep()
                },
                onGoToHousehold,
            )
        }
    }

    @Composable
    internal fun ChangePassword(onClose: () -> Unit) {
        val form = changePassword.uiState.collectAsStateWithLifecycle().value
        // The current password was right and the account has two-step verification: the code screen shows over the
        // form, which keeps what was typed; an accepted code sets the new password (AUTH-04.4).
        SecondFactorHost(
            form.secondFactorNeeded,
            { shown(changePassword::secondFactorShown) },
            changePassword::secondFactorDone,
            changePassword::secondFactorExpired,
            codeStep,
        ) {
            ChangePasswordRoute(changePassword, onClose, {
                changed()
                onClose()
            })
        }
    }

    /**
     * Turning two-step verification on (M2-49.5.5): [onClose] on Back, once the factor is on and when nobody is signed
     * in any more (the start then moves to sign-in and the stack with it). The message on Account is M2-49.5.3's.
     */
    @Composable
    internal fun TotpEnrol(onClose: () -> Unit) = TotpEnrolRoute(twoStep.totpEnrol, onClose, onClose, onClose)

    /** A code step starts for a host: the code model drops what an earlier step left, then the host's flag is spent. */
    private fun shown(spend: () -> Unit) {
        twoStep.code.reset()
        spend()
    }

    private fun changed() {
        changePassword.changedShown()
        account.passwordChanged()
    }
}
