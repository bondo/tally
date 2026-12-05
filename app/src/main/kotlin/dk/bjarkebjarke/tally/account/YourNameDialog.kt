package dk.bjarkebjarke.tally.account

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import dk.bjarkebjarke.tally.R

/** Stub: the row's title only, the test comes first. */
@Composable
internal fun YourNameRow(
    saved: String?,
    onEdit: () -> Unit,
) {
    Text(stringResource(R.string.account_your_name), Modifier.clickable(onClick = onEdit).semantics { saved.orEmpty() })
}
