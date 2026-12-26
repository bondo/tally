package dk.bjarkebjarke.tally.household

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.household.InviteLink
import dk.bjarkebjarke.tally.rememberConfigurationChange

/** The invite's text for the share sheet: M1-20.1 confirmed the format, which [InviteLink] owns. */
internal fun inviteLink(code: String): String = InviteLink.of(code)

/** [viewModel]'s state on the stateless [HouseholdScreen]; a new invite opens the Android share sheet (HH-02). */
@Composable
fun HouseholdRoute(
    viewModel: HouseholdViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
) {
    // Before the first frame (not in an effect after it): an old share code never reaches the screen.
    val uiState = remember(viewModel) { viewModel.apply { visits.opened() }.uiState }
    val changing by rememberUpdatedState(changingConfigurations)
    DisposableEffect(viewModel) { onDispose { if (!changing()) viewModel.visits.closed() } }
    val state by uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    HouseholdScreen(
        state,
        HouseholdActions(
            onBack,
            viewModel::nameChanged,
            viewModel::create,
            viewModel::invite,
            viewModel::revoke,
            { code ->
                shareInvite(context, code)
                viewModel.used(OneOff.ShareCode)
            },
            viewModel::retryInvites,
            ManageActions(viewModel::ask, viewModel::confirm) { viewModel.ask(null) },
            { viewModel.used(OneOff.Message) },
        ),
        modifier,
    )
}

private fun shareInvite(
    context: Context,
    code: String,
) {
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, context.getString(R.string.household_share_text, inviteLink(code)))
    context.startActivity(Intent.createChooser(send, context.getString(R.string.household_invite)))
}
