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

        fun offer(link: String?) {
            InviteLink.code(link)?.let { state.value = it }
        }

        fun clear() {
            state.value = null
        }
    }
