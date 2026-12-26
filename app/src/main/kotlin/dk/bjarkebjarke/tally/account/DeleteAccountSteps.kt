package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult
import dk.bjarkebjarke.tally.domain.account.DeleteAccountRun
import dk.bjarkebjarke.tally.domain.account.RecentSignIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Where [DeleteAccountSteps] keeps its dialog and where a run's end goes. Account, whose dialog can be cancelled, and
 * the start's finish of a deletion, whose cannot ([DeleteAccountUiState.required]), each give their own; how the dialog
 * opens and what closes it stay with them.
 */
internal interface DeleteAccountDialogHost {
    /** The dialog the steps act on; null when there is none, so every step does nothing. */
    val dialog: DeleteAccountUiState?

    /** How often nobody was signed in: the end of a run asked for before the last time is dropped. */
    val signOuts: Int

    fun edit(change: (DeleteAccountUiState) -> DeleteAccountUiState)

    /** [run] (null: nothing to finish) has ended; [submitted] is the dialog it was asked from. */
    fun ended(
        run: DeleteAccountRun?,
        submitted: DeleteAccountUiState,
    )
}

/**
 * The steps of finishing a Delete account dialog (AUTH-04), the same on Account and at the start of the app: the
 * confirm, the password, the code step and the run, one at a time, in [scope]. The password is never saved.
 */
internal class DeleteAccountSteps(
    private val deleteAccount: DeleteAccount,
    private val profiles: AccountProfiles,
    private val host: DeleteAccountDialogHost,
    private val scope: () -> CoroutineScope,
) {
    /** A code follows (a run said so), none accepted or expired since: secondFactorDone() acts only then. */
    @Volatile
    var awaitingCode = false
        private set

    /** "Delete account" in the confirm: the password prompt, or the Google picker. */
    fun confirm() {
        val ui = host.dialog ?: return
        if (ui.busy || ui.step != DeleteAccountStep.Confirm) return
        // A dialog that cannot be cancelled asked the account's method when it chose the confirm: the picker.
        if (!ui.required && profiles.current().hasPassword) {
            host.edit { it.copy(step = DeleteAccountStep.Password, error = null) }
        } else {
            signIn(RecentSignIn.Google, ui)
        }
    }

    fun passwordChanged(password: String) =
        host.edit { it.copy(password = password, passwordWrong = false, error = null) }

    /** "Delete account" at the password prompt. */
    fun submitPassword() {
        val ui = host.dialog ?: return
        if (ui.busy || ui.step != DeleteAccountStep.Password) return
        signIn(RecentSignIn.Password(ui.password), ui)
    }

    /** Show or hide the password's text. */
    fun togglePasswordShown() = host.edit { it.copy(passwordShown = !it.passwordShown) }

    /** The code step has been shown for [DeleteAccountUiState.secondFactorNeeded]; it is spent once. */
    fun secondFactorShown() = host.edit { it.copy(secondFactorNeeded = false) }

    /**
     * The code was accepted (AUTH-04.4, AUTH-09.3): the deletion runs from its first write on, with the marker, as
     * after a recent sign-in that needed no code. Only once per code step and not while a run goes on.
     */
    fun secondFactorDone() {
        val submitted = host.dialog ?: return
        if (!awaitingCode || submitted.busy) return
        launchBusy(submitted, deleting = true) { deleteAccount.afterCode() }
    }

    /**
     * Nothing waits for a code any more, also after a restart (AUTH-09.3): its message shows and the dialog stays.
     * It writes nothing, so it needs no code step.
     */
    fun secondFactorExpired() {
        if (host.dialog?.busy != false) return
        forgetCode()
        host.edit { it.failed(DeleteAccountError.SecondFactorExpired) }
    }

    /** No code step is waited for any more. */
    fun forgetCode() {
        awaitingCode = false
    }

    /** Launches [work], whose end goes to the host as the answer to [submitted]. */
    fun run(
        submitted: DeleteAccountUiState,
        work: suspend () -> DeleteAccountRun?,
    ) {
        val asked = host.signOuts
        scope().launch {
            val run = work()
            if (asked != host.signOuts) return@launch
            awaitingCode = run?.result == DeleteAccountResult.SecondFactorNeeded
            host.ended(run, submitted)
        }
    }

    private fun signIn(
        signIn: RecentSignIn,
        submitted: DeleteAccountUiState,
    ) = launchBusy(submitted) { deleteAccount(signIn) { host.edit { it.copy(deleting = true) } } }

    private fun launchBusy(
        submitted: DeleteAccountUiState,
        deleting: Boolean = false,
        work: suspend () -> DeleteAccountRun,
    ) {
        forgetCode()
        host.edit { it.copy(busy = true, deleting = deleting, passwordWrong = false, error = null) }
        run(submitted, work)
    }
}
