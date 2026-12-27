package dk.bjarkebjarke.tally

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import dk.bjarkebjarke.tally.account.DeleteAccountActions
import dk.bjarkebjarke.tally.account.DeleteAccountDialogs
import dk.bjarkebjarke.tally.secondfactor.SecondFactorSlot
import dk.bjarkebjarke.tally.start.StartUiState

/** What the root shows of a [state] with no gate step: nothing while it is [StartUiState.Loading]. */
@Composable
internal fun BeforeTheGates(
    state: StartUiState,
    finishActions: DeleteAccountActions,
    finishSecondFactor: SecondFactorSlot,
    account: AccountHost?,
) {
    // The start's finish of a deletion (M1-32.8): its dialogs, or the code screen while its prompt needs a code.
    if (state is StartUiState.FinishDeletion) {
        finishSecondFactor(state.ui.secondFactorNeeded) { DeleteAccountDialogs(state.ui, finishActions) }
    }
    if (state is StartUiState.SigningOut) AccountAlone(account)
}

/**
 * Account with no screen under or over it, while a sign-out from before this start still runs (M2-381.2.1): its Back
 * leaves the app, as the system's does, and its rows open nothing.
 */
@Composable
private fun AccountAlone(account: AccountHost?) {
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    account?.invoke({ back?.onBackPressed() }, {}, {}, {})
}
