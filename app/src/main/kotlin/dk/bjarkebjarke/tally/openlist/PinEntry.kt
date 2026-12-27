package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme

/** The list menu's "Pin list", or "Unpin list" when it is [pinned] (LIST-05, wireframe 10). */
@Composable
internal fun PinEntry(
    pinned: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        { Text(stringResource(if (pinned) R.string.open_list_unpin else R.string.open_list_pin)) },
        onClick = onClick,
        leadingIcon = { Icon(painterResource(R.drawable.ic_push_pin), null) },
    )
}

/**
 * The list menu's entries of my own record (wireframe 10): Pin or Unpin, then "Archive list"; on an [archived] list
 * "Bring back" alone, as it has no Pin (LIST-06.3, LIST-06.4). [close] closes the menu.
 */
@Composable
internal fun MarkEntries(
    pinned: Boolean,
    archived: Boolean,
    close: () -> Unit,
    onPin: (Boolean) -> Unit,
    onArchive: (Boolean) -> Unit,
) {
    if (!archived) {
        PinEntry(pinned) {
            close()
            onPin(!pinned)
        }
    }
    DropdownMenuItem(
        { Text(stringResource(if (archived) R.string.open_list_bring_back else R.string.open_list_archive)) },
        onClick = {
            close()
            onArchive(!archived)
        },
        leadingIcon = { Icon(painterResource(R.drawable.ic_archive), null) },
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun PinEntryPreview() {
    TallyTheme { PinEntry(pinned = false) {} }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun MarkEntriesArchivedPreview() {
    TallyTheme { Column { MarkEntries(pinned = false, archived = true, close = {}, onPin = {}, onArchive = {}) } }
}
