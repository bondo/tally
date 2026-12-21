package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing

/** The "I have it" box of the add and the edit sheet (ITEM-01.10, ITEM-04.4): the whole row toggles it. */
@Composable
internal fun HaveBox(
    have: Boolean,
    onHave: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.listRowMin)
            .toggleable(have, role = Role.Checkbox, onValueChange = onHave),
        Arrangement.spacedBy(Spacing.s),
        Alignment.CenterVertically,
    ) {
        Checkbox(have, null)
        Text(stringResource(R.string.item_sheet_have_it), style = MaterialTheme.typography.bodyLarge)
    }
}
