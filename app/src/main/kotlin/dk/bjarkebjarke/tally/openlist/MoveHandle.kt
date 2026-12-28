package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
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

/** [moves] as actions of the row, for TalkBack and switches (ITEM-08.5, M2.md K24). */
@Composable
internal fun Modifier.moveActions(
    moves: List<MoveStep>,
    onMove: (MoveStep) -> Unit,
): Modifier {
    if (moves.isEmpty()) return this
    val actions =
        moves.map { step ->
            CustomAccessibilityAction(stringResource(step.label)) {
                onMove(step)
                true
            }
        }
    return semantics { customActions = actions }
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

/** Says where the moved item landed (M2.md K24), to TalkBack alone: the row itself shows it. */
@Composable
internal fun MovedAnnouncement(moved: Moved?) {
    val said =
        moved?.let { stringResource(R.string.open_list_moved, it.name, it.position, it.total) }.orEmpty()
    Box(
        Modifier.size(Spacing.xxs).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = said
        },
    )
}

/** Scrolls to the moved row once [rows] show it in its new place, if it is not wholly in view (ITEM-08.5). */
@Composable
internal fun KeepMovedInView(
    list: LazyListState,
    rows: List<ListItem>,
    moved: Moved?,
) {
    var done by rememberSaveable { mutableIntStateOf(0) }
    val at = moved?.let { move -> rows.indexOfFirst { it.id == move.itemId } } ?: -1
    if (moved == null || moved.n == done || at != moved.position - 1) return
    LaunchedEffect(moved.n) {
        done = moved.n
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == moved.itemId }
        val end = info.viewportEndOffset - info.afterContentPadding
        if (row == null || row.offset < 0 || row.offset + row.size > end) {
            // The rows end the lazy list: what scrolls above them is before
            list.scrollToItem(info.totalItemsCount - rows.size + at)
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
