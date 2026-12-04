package dk.bjarkebjarke.tally.household

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.domain.NameError

const val CREATE_HOUSEHOLD_BUTTON_TAG = "create_household_button"

/** What the household screen's controls do. */
data class HouseholdActions(
    val onBack: () -> Unit,
    val onName: (String) -> Unit,
    val onCreate: () -> Unit,
)

/** Wireframe 14 (no household yet, HH-01). The members and invites (wireframe 15) are M1-19.4's. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen(
    state: HouseholdUiState,
    actions: HouseholdActions,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.household_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.account_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(horizontal = Sizes.screenGutter)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            if (state.loaded && state.householdId == null) CreateForm(state, actions)
        }
    }
}

@Composable
private fun CreateForm(
    state: HouseholdUiState,
    actions: HouseholdActions,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(Modifier.size(EmptyStateBubble), CircleShape, MaterialTheme.colorScheme.secondaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_home), null, Modifier.size(EmptyStateIcon))
            }
        }
        Text(
            stringResource(R.string.household_none_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.household_none_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        OutlinedTextField(
            state.newName,
            actions.onName,
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.household_name_label)) },
            isError = state.nameError != null,
            supportingText = state.nameError?.let { { Text(stringResource(it.text())) } },
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
        )
        Button(
            actions.onCreate,
            Modifier.fillMaxWidth().testTag(CREATE_HOUSEHOLD_BUTTON_TAG),
            enabled = !state.busy,
        ) { Text(stringResource(R.string.household_create)) }
        state.message?.let { Message(it) }
        HorizontalDivider(Modifier.padding(vertical = Spacing.s))
        Text(
            stringResource(R.string.household_join_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.household_join_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Message(message: HouseholdMessage) {
    Text(
        stringResource(message.text()),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

private fun HouseholdMessage.text(): Int =
    when (this) {
        HouseholdMessage.NeedsConnection -> R.string.needs_connection
        HouseholdMessage.CreateFailed -> R.string.household_create_failed
        HouseholdMessage.AlreadyInHousehold -> R.string.household_already
        HouseholdMessage.InviteFailed -> R.string.household_invite_failed
        HouseholdMessage.RevokeFailed -> R.string.household_revoke_failed
    }

private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.household_name_empty
        NameError.TooLong -> R.string.household_name_long
    }
