package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** What stands under Account's Household row. */
sealed interface HouseholdRow {
    data object Unread : HouseholdRow

    data object None : HouseholdRow

    data class Named(
        val name: String,
    ) : HouseholdRow
}

/** Stub (M2-181.1): nothing is read yet. */
@HiltViewModel
class HouseholdRowViewModel
    @Inject
    constructor(
        val me: CurrentMembership,
        val details: HouseholdDetails,
    ) : ViewModel() {
        val row: StateFlow<HouseholdRow> = MutableStateFlow<HouseholdRow>(HouseholdRow.Unread).asStateFlow()
    }
