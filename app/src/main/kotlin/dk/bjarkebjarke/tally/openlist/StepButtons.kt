package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.StepsOffered

/** Undo and Redo of the open list (ITEM-06, ITEM-07; wireframe 46), at the end of the room they get. */
@Composable
internal fun StepButtons(
    offered: StepsOffered,
    onStep: (redo: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.End) {
        IconButton({ onStep(false) }, enabled = offered.undo) {
            Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.open_list_undo))
        }
        IconButton({ onStep(true) }, enabled = offered.redo) {
            Icon(painterResource(R.drawable.ic_redo), stringResource(R.string.open_list_redo))
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun StepButtonsPreview() {
    TallyTheme {
        Surface { StepButtons(StepsOffered(undo = true), {}) }
    }
}
