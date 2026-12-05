package dk.bjarkebjarke.tally.household

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.household.InviteLink

/** The invite's text for the share sheet: M1-20.1 confirmed the format, which [InviteLink] owns. */
internal fun inviteLink(code: String): String = InviteLink.of(code)

/** [viewModel]'s state on the stateless [HouseholdScreen]; a new invite opens the Android share sheet (HH-02). */
@Composable
fun HouseholdRoute(
    viewModel: HouseholdViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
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
                viewModel.shared()
            },
            viewModel::retryInvites,
            ManageActions(viewModel::ask, viewModel::confirm) { viewModel.ask(null) },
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
