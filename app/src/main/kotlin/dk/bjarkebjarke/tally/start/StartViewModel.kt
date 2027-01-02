package dk.bjarkebjarke.tally.start

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.HomeWait
import dk.bjarkebjarke.tally.account.DeleteAccountActions
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.StartFacts
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.domain.start.startStep
import dk.bjarkebjarke.tally.trace.SectionTracer
import dk.bjarkebjarke.tally.trace.tracedUntilFirst
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The start-up gates (P10, docs/milestones/M1.md section 8) as one state: [startStep] picks the first gate that stops
 * the start (update, sign-in, verified email, name, household notice) or the M1 home (Q1 A). The root hands each
 * value back once a frame showed it ([shown]), for the list delete's resume (M2-21.2): the start never waits for it.
 */
@HiltViewModel
class StartViewModel
    @Inject
    constructor(
        update: UpdateGate,
        private val session: SessionState,
        private val gates: LaterGates,
        @ApplicationScope private val externalScope: CoroutineScope,
        private val resume: ResumeDeletion,
        private val deletes: StartListDeletes,
    ) : ViewModel() {
        /** The home's wait for its lists (M2-46): here, so a recreated activity does not wait again. */
        val homeWait = HomeWait()

        private var checkOnceShown = false
        private var drawn: StartUiState? = null // the value the root last handed to [shown]
        private var resumeBegun = false

        /**
         * What shows while the gates have not answered. A start made while a sign-out still runs (M2-381.2.1: its
         * activity is gone) may get no answer till the clear ends, as a terminating Firestore instance takes no new
         * listener: Account, which follows that sign-out, shows instead of the background.
         */
        private val unanswered =
            if (gates.signOut.running != null) StartUiState.SigningOut else StartUiState.Loading

        val uiState: StateFlow<StartUiState> =
            combine(
                update
                    .updateRequired()
                    .orElse(false)
                    .tracedUntilFirst("gate:update", gates.sections)
                    .onEach { required -> if (!required) beginResume() },
                laterGates(session, gates),
                resume.current,
            ) { required, later, resumed ->
                // START-01.1: no way past it, so it comes before the deletion's check and dialog (M2-369).
                if (required) {
                    StartUiState.Ready(startStep(later.copy(updateRequired = true)))
                } else {
                    when (resumed) {
                        ResumeState.Checking -> {
                            unanswered
                        }

                        // Account, which follows a sign-out, stays: one that succeeds cancels the deletion.
                        ResumeState.Deleting -> {
                            unanswered.takeIf { it is StartUiState.SigningOut } ?: StartUiState.Deleting
                        }

                        is ResumeState.Blocked -> {
                            StartUiState.FinishDeletion(resumed.ui)
                        }

                        is ResumeState.Done -> {
                            StartUiState.Ready(startStep(later), resumed.transferFirst)
                        }
                    }
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), unanswered)

        /** The finish of an unfinished deletion, also while nothing shows [uiState] (AUTH-04.5). */
        val deletion: StateFlow<ResumeState> = resume.current

        /** What the controls of the finish of an unfinished deletion (M1-32.8) do; the dialog cannot be cancelled. */
        val finishActions =
            DeleteAccountActions(
                onCancel = resume::dismissed,
                onConfirm = resume::confirm,
                onPassword = resume::passwordChanged,
                onSubmit = resume::submitPassword,
                onTogglePassword = resume::togglePasswordShown,
                onGoToHousehold = {},
            )

        /**
         * The root drew [state] (TallyApp, the frame after its composition): [StartListDeletes] starts the list
         * delete's resume in the application scope once a signed-in start passed the gates (M2-21.2), never before.
         */
        fun shown(state: StartUiState) {
            drawn = state
            deletes.shown(state)
            if (checkOnceShown && state is StartUiState.Ready) checkAgain()
        }

        /** Wireframe 38 after the finish (OK or Go to household) was seen. */
        fun transferFirstSeen() = resume.transferFirstSeen()

        /** The code screen for the start's finish of a deletion (AUTH-04.4): shown, accepted or expired. */
        fun secondFactorShown() = resume.secondFactorShown()

        fun secondFactorDone() = resume.secondFactorDone()

        fun secondFactorExpired() = resume.secondFactorExpired()

        /**
         * The user has seen the notice step's [notice], which the tapped dialog shows (M1-186's button until M1-21's
         * dialog): it ends, and the self-heal's new check and its writes (the clear, then the copy's deletion) run in
         * [externalScope], the application's, so leaving the app right after does not end them halfway.
         */
        fun acknowledgeNotice(notice: HouseholdNotice) {
            externalScope.launch { gates.notices.acknowledge(notice) }
        }

        /**
         * The activity started (M2-117): the self-heal checks again; a new activity once [shown] drew a start. The list
         * delete's resume gets the start's value again (M2-173), as the root hands on only a new one; not a value this
         * process has not drawn yet (#713).
         */
        fun foregrounded() {
            val state = uiState.value
            if (state == drawn) deletes.shown(state)
            if (state is StartUiState.Ready) checkAgain() else checkOnceShown = true
        }

        /**
         * The unfinished deletion starts at the update gate's first answer that needs no update, once: a version too
         * old may lack what it needs, so the marker waits for the start after the update. A run already going when a
         * new minimum arrives goes on behind the update screen.
         */
        private fun beginResume() {
            if (resumeBegun) return
            resumeBegun = true
            resume.begin(viewModelScope, session)
        }

        private fun checkAgain() {
            checkOnceShown = false
            externalScope.launch { gates.notices.recheck() }
        }

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }

/**
 * A failing source ends its own flow with [fallback] (checklist section 4: errors become state), so the other sources
 * stay observed and the next signed-in start asks the source again. The fallback is the safe side of each gate: no
 * update is blocked, email and name count as missing (their step), a missing notice is dropped, a failing session is
 * signed out.
 */
private fun <T> Flow<T>.orElse(fallback: T): Flow<T> = catch { emit(fallback) }

/** The sources of the gates after sign-in (verified email, name, household notice) and the gates' trace sections. */
class LaterGates
    @Inject
    constructor(
        val email: EmailVerification,
        val name: NameState,
        val notices: HouseholdNotices,
        /** Where every gate's section goes, the update gate's too (M2-153). */
        val sections: SectionTracer,
        /** Not a gate: a sign-out that still runs when the start is made can keep the gates from answering. */
        val signOut: SignOut,
    )

/** The gates after the update gate. Signed out stops at sign-in without asking the later gates (no account yet). */
@OptIn(ExperimentalCoroutinesApi::class)
private fun laterGates(
    session: SessionState,
    gates: LaterGates,
): Flow<StartFacts> =
    session.signedIn().orElse(false).flatMapLatest { signedIn ->
        if (signedIn) {
            combine(
                gates.email
                    .verified()
                    .orElse(false)
                    .tracedUntilFirst("gate:emailVerified", gates.sections),
                gates.name
                    .saved()
                    .orElse(false)
                    .tracedUntilFirst("gate:name", gates.sections),
                gates.notices
                    .pending()
                    .orElse(null)
                    .tracedUntilFirst("gate:selfHeal", gates.sections),
            ) { verified, saved, notice ->
                StartFacts(false, signedIn = true, emailVerified = verified, nameSaved = saved, notice = notice)
            }
        } else {
            flowOf(StartFacts(false, signedIn = false, emailVerified = true, nameSaved = true, notice = null))
        }
    }

sealed interface StartUiState {
    /** Not known yet whether anyone is signed in: the root shows its background only. */
    data object Loading : StartUiState

    /**
     * The gates have not answered since a start made while a sign-out ran, whoever asked for it (Account, the verify
     * email step or an account deletion): the root shows Account.
     */
    data object SigningOut : StartUiState

    /** [route] is the first gate that stops, with wireframe 38 first when [transferFirst] (M1-32.8). */
    data class Ready(
        val route: StartStep,
        val transferFirst: Boolean = false,
    ) : StartUiState

    /** An unfinished account deletion goes on, which can take minutes (M3-13.3.1.1): the root says so. */
    data object Deleting : StartUiState

    /** An unfinished account deletion (M1-32.8) needs the user before the gates after the update gate: its dialog. */
    data class FinishDeletion(
        val ui: DeleteAccountUiState,
    ) : StartUiState
}
