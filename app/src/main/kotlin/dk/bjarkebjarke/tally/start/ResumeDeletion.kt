package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.account.DeleteAccountDialogHost
import dk.bjarkebjarke.tally.account.DeleteAccountStep
import dk.bjarkebjarke.tally.account.DeleteAccountSteps
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.account.finished
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult
import dk.bjarkebjarke.tally.domain.account.DeleteAccountRun
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where the start's finish of an unfinished account deletion (M1-32.8) is. */
sealed interface ResumeState {
    /** The resume has not answered yet: the gates wait. */
    data object Checking : ResumeState

    /** The deletion goes on, which can take minutes (AUTH-04.5): the gates wait. */
    data object Deleting : ResumeState

    /** Nothing more to finish; [transferFirst] shows wireframe 38 first (the user is an owner with other members). */
    data class Done(
        val transferFirst: Boolean = false,
    ) : ResumeState

    /** The deletion needs the user (the recent sign-in) or a retry: the gates wait, [ui] is the dialog. */
    data class Blocked(
        val ui: DeleteAccountUiState,
    ) : ResumeState
}

/**
 * The start's finish of an account deletion the marker says is unfinished (M1-32.8, AUTH-04), after the update gate
 * (M2-369) and before the other start gates: [DeleteAccount.resume] once per start, and only once no update is needed.
 * While it goes on the start says so ([ResumeState.Deleting], M3-13.3.1.1).
 * It asks for the recent sign-in when Firebase wants one (the password prompt,
 * or the confirm that opens the Google picker), offline or failed it shows the error with the message that the
 * deletion finishes at the next start and a retry. None of it can be cancelled: going on to the gates would let the
 * name gate (AUTH-12) make a new users doc that the next start deletes again. One that takes another day shows
 * wireframe 52 again, whose button closes the app (AUTH-04.5). Transfer first goes on to the gates and
 * shows wireframe 38 ([ResumeState.Done.transferFirst]). Nobody signed in, by the session, ends all of it with the
 * typed password (M2-180.7): the signed-out cleanup deletes the marker with the phone's data, so the deletion is not
 * resumed (signing out cancels it).
 */
class ResumeDeletion
    @Inject
    constructor(
        private val deleteAccount: DeleteAccount,
        private val profiles: AccountProfiles,
    ) {
        private val state = MutableStateFlow<ResumeState>(ResumeState.Checking)
        val current: StateFlow<ResumeState> = state.asStateFlow()
        private var scope: CoroutineScope? = null

        /** How often nobody was signed in: the end of a run asked for before the last time is dropped. */
        private var signOuts = 0

        private val steps =
            DeleteAccountSteps(
                deleteAccount,
                profiles,
                object : DeleteAccountDialogHost {
                    override val dialog get() = (state.value as? ResumeState.Blocked)?.ui

                    override val signOuts get() = this@ResumeDeletion.signOuts

                    override fun edit(change: (DeleteAccountUiState) -> DeleteAccountUiState) {
                        val ui = dialog ?: return
                        state.value = ResumeState.Blocked(change(ui))
                    }

                    override fun ended(
                        run: DeleteAccountRun?,
                        submitted: DeleteAccountUiState,
                    ) {
                        state.value = after(run, dialog ?: submitted, submitted)
                    }
                },
            ) { checkNotNull(scope) }

        /** Runs the resume once, in [scope] (the start view model's). */
        fun begin(
            scope: CoroutineScope,
            session: SessionState,
        ) {
            this.scope = scope
            steps.run(DeleteAccountUiState(required = true)) {
                // Not once a sign-out has ended it.
                deleteAccount.resume { state.compareAndSet(ResumeState.Checking, ResumeState.Deleting) }
            }
            // Watched after the run has asked, so a session that is signed out at once still drops its end. A failing
            // session counts as signed out, as at the start-up root.
            scope.launch {
                session.signedIn().catch { emit(false) }.collect { signedIn ->
                    if (!signedIn) {
                        // The prompt, the typed password, the code step and wireframe 38 go. A run goes on.
                        signOuts++
                        steps.forgetCode()
                        state.value = ResumeState.Done()
                    }
                }
            }
        }

        /** The error dialog's button: try again. Nothing else can be dismissed. */
        fun dismissed() {
            val ui = (state.value as? ResumeState.Blocked)?.ui ?: return
            if (ui.busy || ui.step != DeleteAccountStep.None || ui.error == null) return
            val blocked = ui.copy(busy = true, deleting = true)
            state.value = ResumeState.Blocked(blocked)
            steps.run(blocked) { deleteAccount.resume() }
        }

        /** "Delete account" at the confirm of a Google account: the picker. */
        fun confirm() = steps.confirm()

        fun passwordChanged(password: String) = steps.passwordChanged(password)

        /** "Delete account" at the password prompt. */
        fun submitPassword() = steps.submitPassword()

        fun togglePasswordShown() = steps.togglePasswordShown()

        /** The code step has been shown for [DeleteAccountUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = steps.secondFactorShown()

        /**
         * The code was accepted (AUTH-04.4, AUTH-09.3): the finish goes on as after a recent sign-in that needed no
         * code, with the marker. Only once per code step and not while a run goes on.
         */
        fun secondFactorDone() = steps.secondFactorDone()

        /**
         * Nothing waits for a code any more (AUTH-09.3): its message shows and the prompt stays. It writes nothing,
         * so it needs no code step: after a restart the code screen can come back with none.
         */
        fun secondFactorExpired() = steps.secondFactorExpired()

        /** Wireframe 38 was seen (OK or Go to household). */
        fun transferFirstSeen() {
            if (state.value == ResumeState.Done(transferFirst = true)) state.value = ResumeState.Done()
        }

        /** The state after [run] (null: no marker) of what was asked from [submitted]; [ui] is the dialog now. */
        private fun after(
            run: DeleteAccountRun?,
            ui: DeleteAccountUiState,
            submitted: DeleteAccountUiState,
        ): ResumeState =
            when {
                run == null || run.result == DeleteAccountResult.Deleted -> ResumeState.Done()
                run.result == DeleteAccountResult.TransferFirst -> ResumeState.Done(transferFirst = true)
                run.result == DeleteAccountResult.SignInAgain -> ResumeState.Blocked(signInAgain(profiles, submitted))
                else -> ResumeState.Blocked(ui.finished(run, submitted))
            }
    }

/** Firebase wants a recent sign-in: the password prompt, or the confirm for the picker (a Google account). */
private fun signInAgain(
    profiles: AccountProfiles,
    submitted: DeleteAccountUiState,
): DeleteAccountUiState {
    val step = if (profiles.current().hasPassword) DeleteAccountStep.Password else DeleteAccountStep.Confirm
    return submitted.copy(busy = false, deleting = false, step = step, error = null, passwordWrong = false)
}
