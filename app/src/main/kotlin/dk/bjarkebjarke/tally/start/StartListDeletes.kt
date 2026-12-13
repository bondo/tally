package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.start.StartStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PLAN 3.1 Delete list's resume at each signed-in start (M2-21.2): [Lists.finishDeletes] once per process and signed-in
 * user, launched in the application [scope] once the start's value is the home or a household notice over it (the
 * signed-in gates have passed). So the resume never holds the start or its first frame (#713), and offline, where its
 * wait does not answer, it just waits. A value back at sign-in (signed out) ends a resume still running and lets the
 * next signed-in value run it again, for whoever signs in next. Values that change nothing: loading, the update gate,
 * the verify and name steps, the finish of an account deletion. One per process, so a recreated activity's start does
 * not run it again.
 */
@Singleton
class StartListDeletes
    @Inject
    constructor(
        private val lists: Lists,
        @ApplicationScope private val scope: CoroutineScope,
    ) {
        private val lock = Any()
        private var resume: Job? = null // this sign-in's, also once it ended; read and written under lock

        /** Each value the start takes, after it is computed (StartViewModel). */
        fun shown(state: StartUiState) {
            val route = (state as? StartUiState.Ready)?.route ?: return
            synchronized(lock) {
                when (route) {
                    StartStep.Home, is StartStep.Notice -> {
                        if (resume == null) resume = scope.launch { lists.finishDeletes() }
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
