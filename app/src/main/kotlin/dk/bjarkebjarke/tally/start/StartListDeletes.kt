package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.start.StartStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The lists' work at each signed-in start: PLAN 3.1 Delete list's resume (M2-21.2), [Lists.finishDeletes], and beside
 * it the pruning of the last-opened times (L18, M2-175), [LastOpenedPrune]. Each once per process and sign-in,
 * launched in the application [scope] once the root drew the home or a household notice over it (the signed-in gates
 * have passed; StartViewModel.shown). So the resume never holds the start or its first frame (#713), and offline,
 * where its wait does not answer, it just waits. A value back at sign-in (signed out) ends a resume still running and
 * lets the next signed-in value run it again, for whoever signs in next; every switch of user passes through it.
 * The update gate answers from the stored minimum before it has read the live one (M2-45), so an app below a newer
 * minimum can start the resume in that round trip; the update gate that follows does not end it.
 * Values that change nothing: loading, the update gate, the verify and name steps, the finish of an account deletion.
 * One per process, so a recreated activity's start (a warm start) does not run it again: a list flagged since waits
 * for the next process.
 */
@Singleton
class StartListDeletes
    @Inject
    constructor(
        private val lists: Lists,
        private val prune: LastOpenedPrune,
        @ApplicationScope private val scope: CoroutineScope,
    ) {
        private val lock = Any()
        private var resume: Job? = null // this sign-in's, also once it ended; read and written under lock

        /** Each value of the start, once the root drew it. */
        fun shown(state: StartUiState) {
            val route = (state as? StartUiState.Ready)?.route ?: return
            synchronized(lock) {
                when (route) {
                    StartStep.Home, is StartStep.Notice -> {
                        if (resume == null) {
                            resume =
                                scope.launch {
                                    launch { prune.run() } // beside the resume: neither waits for the other
                                    lists.finishDeletes()
                                }
                        }
                    }

                    StartStep.SignIn -> {
                        resume?.cancel()
                        resume = null
                    }

                    StartStep.Update, StartStep.VerifyEmail, StartStep.EnterName -> {
                        Unit
                    }
                }
            }
        }
    }
