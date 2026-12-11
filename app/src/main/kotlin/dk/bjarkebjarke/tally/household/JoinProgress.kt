package dk.bjarkebjarke.tally.household

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the user's own join is open, shared by [dk.bjarkebjarke.tally.join.JoinViewModel] (which sets it) and
 * [HouseholdViewModel] (which listens, #724/#732): a join's local write shows the new `householdId` before the batch
 * commits, so the household listeners start early and the rules refuse them.
 */
@Singleton
class JoinProgress
    @Inject
    constructor() {
        private val open = MutableStateFlow(false)
        val joining: StateFlow<Boolean> = open.asStateFlow()

        fun started() {
            open.value = true
        }

        fun done() {
            open.value = false
        }
    }
