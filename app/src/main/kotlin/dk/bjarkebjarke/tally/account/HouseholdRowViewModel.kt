package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** What stands under Account's Household row (wireframe 18). */
sealed interface HouseholdRow {
    /** Not known: nobody is signed in, or the household is not read yet or could not be read. */
    data object Unread : HouseholdRow

    /** The user is in no household (owner decision 7972141982 item 4): the row says "None". */
    data object None : HouseholdRow

    data class Named(
        val name: String,
    ) : HouseholdRow
}

/**
 * The row under Account's Household title: that of the signed-in user's household. It reads that one document while the
 * row is shown, and for a short while after; then nothing is kept, so the next account to open the screen never sees an
 * earlier name.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HouseholdRowViewModel
    @Inject
    constructor(
        me: CurrentMembership,
        private val details: HouseholdDetails,
    ) : ViewModel() {
        val row: StateFlow<HouseholdRow> =
            me
                .current()
                .distinctUntilChanged()
                .flatMapLatest(::rowOf)
                .stateIn(
                    viewModelScope,
                    SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS, replayExpirationMillis = 0),
                    HouseholdRow.Unread,
                )

        private fun rowOf(user: CurrentUser?): Flow<HouseholdRow> {
            val id = user?.householdId
            return when {
                user == null -> flowOf(HouseholdRow.Unread)

                id == null -> flowOf(HouseholdRow.None)

                // Unread while the other household's is read.
                else -> details.household(id).map(::rowOf).onStart { emit(HouseholdRow.Unread) }
            }
        }

        private fun rowOf(household: HouseholdState): HouseholdRow =
            when (household) {
                is HouseholdState.Live -> HouseholdRow.Named(household.name)

                // Also a create or join not committed yet (#724), so a refused read is not called "None".
                HouseholdState.Gone, HouseholdState.Failed -> HouseholdRow.Unread
            }
    }

private const val STOP_TIMEOUT_MS = 5_000L
