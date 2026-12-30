package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.start.StartStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The lists' work at each signed-in start: PLAN 3.1 Delete list's resume (M2-21.2), [Lists.finishDeletes], and beside
 * it the pruning of the last-opened times (L18, M2-175), [LastOpenedPrune], and the check of what an earlier process
 * left unanswered (M2-213), [LostAfterRestart]. All are launched in the application
 * [scope] once the root drew the home or a household notice over it (the signed-in gates have passed;
 * StartViewModel.shown). So the resume never holds the start or its first frame (#713), and offline, where its wait
 * does not answer, it just waits. A value back at sign-in (signed out) ends each one still running and lets the next
 * signed-in value run them again, for whoever signs in next; every switch of user passes through it.
 * The update gate answers from the stored minimum before it has read the live one (M2-45), so an app below a newer
 * minimum can start the resume in that round trip; the update gate that follows does not end it.
 * So does the email gate after a start with an expired token (M2-342): the new token can say not verified after the
 * home was drawn. A resume it refused then counts as run, and the next process runs it.
 * Values that change nothing: loading, the update gate, the verify and name steps, the finish of an account deletion.
 * The resume: one complete run per process ([FinishedDeletes.complete]), so a later home (a warm start) does not run it
 * again: a list flagged since waits for the next process. A run the server did not answer (a start offline with nothing
 * queued) or whose pass stopped in the middle does not count (M2-173, #874): the next home or notice, or the app coming
 * to the front at one (StartViewModel.foregrounded), runs it again. After a run that left lists
 * [FinishedDeletes.waiting] the first of these on a later day does (M3-12.1.2). One that comes while a run still waits
 * starts no other, also when that run then ends unanswered. The prune has a job of its own, so neither waits for the
 * other, and it runs once per sign-in however often the resume runs: offline it waits for the server's answer instead
 * of ending.
 * The check runs again at each of those homes unless one still runs: offline it waits for the network (M2-213.4), it
 * gives up when the server does not answer, and a loss whose message was not shown to its end is found again.
 */
@Singleton
class StartListDeletes
    @Inject
    constructor(
        private val lists: Lists,
        private val prune: LastOpenedPrune,
        private val lost: LostAfterRestart,
        @ApplicationScope private val scope: CoroutineScope,
        private val clock: Clock = Clock.systemUTC(),
    ) {
        private val lock = Any()
        private var resume: Job? = null // this sign-in's, also once it ended complete; read and written under lock
        private var waiting: LocalDate? = null // the day it began, when it left lists for a later one; under lock
        private var pruning: Job? = null // this sign-in's, also once it ended, with or without an answer; under lock
        private var checking: Job? = null // the last check of what an earlier process left; under lock

        /** Each value of the start, once the root drew it, and the one it shows when the app comes to the front. */
        fun shown(state: StartUiState) {
            val route = (state as? StartUiState.Ready)?.route ?: return
            synchronized(lock) {
                when (route) {
                    StartStep.Home, is StartStep.Notice -> {
                        if (pruning == null) pruning = scope.launch { prune.run() }
                        if (checking?.isActive != true) checking = scope.launch { lost.run() }
                        if (resume == null || waiting !in setOf(null, today())) run()
                    }

                    StartStep.SignIn -> {
                        pruning?.cancel()
                        pruning = null
                        checking?.cancel()
                        checking = null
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
            val day = today() // when it begins: one that runs past the day's end looks once more
            val job =
                scope.launch(start = CoroutineStart.LAZY) {
                    val finished = lists.finishDeletes()
                    ended(coroutineContext.job, finished.complete, day.takeIf { finished.waiting.isNotEmpty() })
                }
            resume = job
            waiting = null
            job.start()
        }

        private fun today(): LocalDate = HistoryBudget.dayOf(clock.instant())

        /**
         * Lets the next home run it again, unless [job] was [complete], and then the next one on another day than
         * [waitedOn]; neither when a sign-out has replaced [job] since.
         */
        private fun ended(
            job: Job,
            complete: Boolean,
            waitedOn: LocalDate?,
        ) = synchronized(lock) {
            if (resume === job) {
                if (complete) waiting = waitedOn else resume = null
            }
        }
    }
