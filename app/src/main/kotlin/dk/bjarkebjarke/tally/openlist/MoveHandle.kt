package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.MoveStep
import java.time.Instant

private val MoveStep.label: Int
    get() =
        when (this) {
            MoveStep.TOP -> R.string.open_list_move_top
            MoveStep.UP -> R.string.open_list_move_up
            MoveStep.DOWN -> R.string.open_list_move_down
            MoveStep.BOTTOM -> R.string.open_list_move_bottom
        }

private val MoveStep.icon: Int
    get() =
        when (this) {
            MoveStep.TOP -> R.drawable.ic_vertical_align_top
            MoveStep.UP -> R.drawable.ic_arrow_upward
            MoveStep.DOWN -> R.drawable.ic_arrow_downward
            MoveStep.BOTTOM -> R.drawable.ic_vertical_align_bottom
        }

/**
 * The handle at the end of a row in My order (wireframes 75 to 78): a tap opens the menu of the [moves] that are
 * possible.
 */
@Composable
internal fun MoveHandle(
    item: ListItem,
    moves: List<MoveStep>,
    onMove: (MoveStep) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        val name = stringResource(R.string.open_list_move_handle, item.name)
        IconButton(
            { open = true },
            Modifier.size(Sizes.minTouchTarget).semantics { contentDescription = name },
        ) {
            Icon(
                painterResource(R.drawable.ic_drag_indicator),
                null,
                tint =
                    if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(open, { open = false }) {
            moves.forEach { step ->
                DropdownMenuItem(
                    { Text(stringResource(step.label)) },
                    onClick = {
                        open = false
                        onMove(step)
                    },
                    leadingIcon = { Icon(painterResource(step.icon), null) },
                )
            }
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun MoveHandlePreview() {
    TallyTheme {
        Surface { MoveHandle(PREVIEW_ITEM, MoveStep.entries) {} }
    }
}

private val PREVIEW_ITEM = ListItem("m", "Milk", false, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u")
