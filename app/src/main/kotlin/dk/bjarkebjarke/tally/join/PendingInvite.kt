package dk.bjarkebjarke.tally.join

import dk.bjarkebjarke.tally.domain.household.InviteLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The invite code of the last link opened (HH-03), held for the process: a signed-out user signs in, verifies and
 * saves a name first (P10), and the join screen then opens with this code. Only a link that [InviteLink] reads counts.
 */
@Singleton
class PendingInvite
    @Inject
    constructor() {
        private val state = MutableStateFlow<String?>(null)
        val code: StateFlow<String?> = state.asStateFlow()

        // Set once this process has offered, cleared or restored a code: a bundle saved earlier is then stale.
        private var touched = false

        fun offer(link: String?) {
            InviteLink.code(link)?.let {
                state.value = it
                touched = true
            }
        }

        /**
         * The link saved with an activity, for a process that just started (an empty holder). After this process
         * offered or cleared a code, an older activity's saved link is stale and is ignored.
         */
        fun restore(link: String?) {
            if (!touched) offer(link)
            touched = true
        }

        fun clear() {
            state.value = null
            touched = true
        }
    }
