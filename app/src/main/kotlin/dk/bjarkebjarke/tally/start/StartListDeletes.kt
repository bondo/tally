package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject
import javax.inject.Singleton

/** M2-21.2: the list delete's resume at each signed-in start. Not yet wired: the tests come first. */
@Singleton
class StartListDeletes
    @Inject
    constructor(
        val lists: Lists,
        @ApplicationScope val scope: CoroutineScope,
    ) {
        /** The start's [state], each value it takes. */
        fun shown(state: StartUiState) {
            if (state is StartUiState.Ready) return
        }
    }
