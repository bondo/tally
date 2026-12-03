package dk.bjarkebjarke.tally.household

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** [viewModel]'s state on the stateless [HouseholdScreen]. */
@Composable
fun HouseholdRoute(
    viewModel: HouseholdViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    HouseholdScreen(
        state,
        HouseholdActions(
            onBack,
            viewModel::nameChanged,
            viewModel::create,
        ),
        modifier,
    )
}
