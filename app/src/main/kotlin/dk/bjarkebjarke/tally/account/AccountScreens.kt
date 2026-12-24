package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dk.bjarkebjarke.tally.rememberConfigurationChange
import dk.bjarkebjarke.tally.secondfactor.SecondFactorHost
import dk.bjarkebjarke.tally.secondfactor.SecondFactorRoute
import dk.bjarkebjarke.tally.secondfactor.SecondFactorStep
import dk.bjarkebjarke.tally.totp.TotpEnrolRoute
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import dk.bjarkebjarke.tally.totp.TotpTurnOffDialog
import dk.bjarkebjarke.tally.totp.TotpTurnOffViewModel
import dk.bjarkebjarke.tally.totp.TwoStepModels

/** What Account shows about its user: the saved name (AUTH-12) and the household row (M2-181.1). */
class ProfileModels(
    val yourName: YourNameViewModel,
    val householdRow: HouseholdRowViewModel,
)

/**
 * Account and Change password as the app hosts them (M1-22.3): a change or a two-step turn-on (#863), also one
 * answered after Back, is told on Account; leaving Account drops what would open a dialog; once Account is on top
 * (RESUMED, not drawn under a back swipe) the form is emptied unless a change runs.
 */
class AccountScreens(
    private val account: AccountViewModel,
    profile: ProfileModels,
    private val deleteAccount: DeleteAccountViewModel,
    private val export: ExportViewModel,
    private val changePassword: ChangePasswordViewModel,
    twoStep: TwoStepModels,
) {
    private val yourName = profile.yourName
    private val householdRow = profile.householdRow

    private val totpEnrol = twoStep.enrol
    private val totpTurnOff = twoStep.turnOff
    private val code = twoStep.code

    /** The code screen (AUTH-04.4, wireframe 31) as Change password and Delete account host it. */
    private val codeStep: SecondFactorStep = { onBack, onDone, onStartAgain ->
        SecondFactorRoute(code, onBack, onDone, onStartAgain)
    }

    @Composable
    internal fun Account(
        onBack: () -> Unit,
        onChangePassword: () -> Unit,
        onTurnOnTwoStep: () -> Unit,
        onGoToHousehold: () -> Unit,
        changingConfigurations: () -> Boolean = rememberConfigurationChange(),
    ) {
        // Here and not in the route: the code step takes the route's place without Account being left.
        DropOnLeave(changingConfigurations)
        val form = changePassword.uiState.collectAsStateWithLifecycle().value
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val onTop = lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
        SideEffect(form.changed, form.busy, onTop) {
            if (form.changed) changed()
            if (onTop) changePassword.closed()
        }
        TellTurnedOn(onTop)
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
        DeleteAccountCodeStep {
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
                {
                    // R1-02: the dialog opens clean, with nothing of an earlier attempt.
                    totpTurnOff.opened()
                    confirming = true
                },
                twoStepOn = turnOff.on,
                household = householdRow.row.collectAsStateWithLifecycle().value,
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
    }

    /** Account left, not by a configuration change (#863): no question or check of this visit opens a dialog later. */
    @Composable
    private fun DropOnLeave(changingConfigurations: () -> Boolean) {
        val changing by rememberUpdatedState(changingConfigurations)
        DisposableEffect(Unit) {
            onDispose {
                if (!changing()) {
                    account.cancelSignOut()
                    deleteAccount.closed()
                }
            }
        }
    }

    /**
     * A turn-on answered after Back: the enrol screen is gone, so Account tells it. On top only: under a back swipe
     * the enrol screen is still there and follows it itself.
     */
    @Composable
    private fun TellTurnedOn(onTop: Boolean) {
        val enrolled =
            totpEnrol.uiState
                .collectAsStateWithLifecycle()
                .value.done
        SideEffect(enrolled, onTop) {
            if (enrolled && onTop) {
                totpEnrol.doneShown()
                account.twoStepChanged(true)
                totpTurnOff.opened()
            }
        }
    }

    /** A Delete account sign-in (password or Google) needs a code: the code screen shows over [content]. */
    @Composable
    private fun DeleteAccountCodeStep(content: @Composable () -> Unit) {
        val deleting = deleteAccount.uiState.collectAsStateWithLifecycle().value
        SecondFactorHost(
            deleting.secondFactorNeeded,
            { shown(deleteAccount::secondFactorShown) },
            deleteAccount::secondFactorDone,
            deleteAccount::secondFactorExpired,
            codeStep,
            content,
        )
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

    /** A code step starts for a host: the code model drops what an earlier step left, then the host's flag is spent. */
    private fun shown(spend: () -> Unit) {
        code.reset()
        spend()
    }

    private fun changed() {
        changePassword.changedShown()
        account.passwordChanged()
    }
}
