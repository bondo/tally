package dk.bjarkebjarke.tally.openlist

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

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun PinEntryPreview() {
    TallyTheme { PinEntry(pinned = false) {} }
}
