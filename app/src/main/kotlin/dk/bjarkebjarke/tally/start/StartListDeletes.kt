package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.start.StartStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The lists' work at each signed-in start: PLAN 3.1 Delete list's resume (M2-21.2), [Lists.finishDeletes], and beside
 * it the pruning of the last-opened times (L18, M2-175), [LastOpenedPrune]. Each once per process and sign-in,
 * launched in the application [scope] once the root drew the home or a household notice over it (the signed-in gates
 * have passed; StartViewModel.shown). So the resume never holds the start or its first frame (#713), and offline,
 * where its wait does not answer, it just waits. A value back at sign-in (signed out) ends each one still running and
 * lets the next signed-in value run both again, for whoever signs in next; every switch of user passes through it.
 * The update gate answers from the stored minimum before it has read the live one (M2-45), so an app below a newer
 * minimum can start the resume in that round trip; the update gate that follows does not end it.
 * Values that change nothing: loading, the update gate, the verify and name steps, the finish of an account deletion.
 * One complete run per process ([FinishedDeletes.complete]), so a later home (a warm start) does not run it again: a
 * list flagged since waits for the next process. A run the server did not answer (a start offline with nothing queued)
 * or whose pass stopped in the middle does not count (M2-173, #874): the next home or notice, or the app coming to the
 * front at one (StartViewModel.foregrounded), runs it again. One that comes while a run still waits starts no other,
 * also when that run then ends unanswered. The prune has a job of its own, so neither waits for the other, and it runs
 * once per sign-in however often the resume runs: offline it waits for the server's answer instead of ending.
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
        private var resume: Job? = null // this sign-in's, also once it ended complete; read and written under lock
        private var pruning: Job? = null // as resume, but a later run of the resume starts no other: it waits itself

        /** Each value of the start, once the root drew it, and the one it shows when the app comes to the front. */
        fun shown(state: StartUiState) {
            val route = (state as? StartUiState.Ready)?.route ?: return
            synchronized(lock) {
                when (route) {
                    StartStep.Home, is StartStep.Notice -> {
                        if (pruning == null) pruning = scope.launch { prune.run() }
                        if (resume == null) run()
                    }

                    StartStep.SignIn -> {
                        pruning?.cancel()
                        pruning = null
                        resume?.cancel()
                        resume = null
                    }

                    StartStep.Update, StartStep.VerifyEmail, StartStep.EnterName -> {
                        Unit
                    }
                }
            }
        }

        /** Under [lock]. Started only once [resume] holds it: a run can end before its start returns. */
        private fun run() {
            val job =
                scope.launch(start = CoroutineStart.LAZY) {
                    if (!lists.finishDeletes().complete) release(coroutineContext.job)
                }
            resume = job
            job.start()
        }

        /** Lets the next home run it again, unless a sign-out has replaced [ended] since. */
        private fun release(ended: Job) =
            synchronized(lock) {
                if (resume === ended) resume = null
            }
    }
