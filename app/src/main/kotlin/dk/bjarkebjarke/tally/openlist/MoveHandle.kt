package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.MoveStep
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

private val MoveStep.entry: Pair<Int, Int>
    get() =
        when (this) {
            MoveStep.TOP -> R.string.open_list_move_top to R.drawable.ic_vertical_align_top
            MoveStep.UP -> R.string.open_list_move_up to R.drawable.ic_arrow_upward
            MoveStep.DOWN -> R.string.open_list_move_down to R.drawable.ic_arrow_downward
            MoveStep.BOTTOM -> R.string.open_list_move_bottom to R.drawable.ic_vertical_align_bottom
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
            CustomAccessibilityAction(stringResource(step.entry.first)) {
                onMove(step)
                true
            }
        }
    return semantics { customActions = actions }
}

/**
 * The open list's [content], and in its corner what says where the [moved] item landed (M2.md K24), to TalkBack and
 * switches alone: the rows themselves show it. That is always there, as only a change of a live region is said, takes
 * no room in the layout, and comes after [content], which would else cover it from TalkBack. Its words go after a
 * while: the number would else be found there when it is no longer true.
 */
@Composable
internal fun AnnouncingColumn(
    moved: Moved?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val words = moved?.let { stringResource(R.string.open_list_moved, it.name, it.position, it.total) }.orEmpty()
    // A move made before this screen was (a rotation) has been said
    var over by remember { mutableIntStateOf(moved?.n ?: 0) }
    LaunchedEffect(moved?.n) {
        if (moved == null || moved.n == over) return@LaunchedEffect
        delay(SAID_MS)
        over = moved.n
    }
    // The same words for the next move would be no change: every other move ends in a mark that is not read out
    val said =
        when {
            moved == null || moved.n == over -> ""
            moved.n % 2 == 0 -> words + UNSEEN
            else -> words
        }
    Box(modifier) {
        Column(Modifier.fillMaxSize(), content = content)
        Box(
            Modifier.size(Spacing.xxs).semantics {
                liveRegion = LiveRegionMode.Polite
                // No label rather than an empty one, which TalkBack could stop at and find nothing to read
                if (said.isNotEmpty()) contentDescription = said
            },
        )
    }
}

/**
 * Keeps one row composed wherever it goes: the one last moved. A row that leaves the screen would else be made anew
 * when scrolled to, and TalkBack or a switch would lose its place on it (M2.md K24).
 */
internal class MovedPin {
    private var held: PinnableContainer.PinnedHandle? = null

    fun hold(row: PinnableContainer?) {
        val before = held
        held = row?.pin()
        before?.release()
    }
}

/**
 * Scrolls to the moved row once [rows] show it in its new place, or after a while wherever another change has left it,
 * if it is not wholly in view (ITEM-08.5). [uncovered] is the room under the last row that no bar lies over now: a row
 * may stand in it.
 */
@Composable
internal fun KeepMovedInView(
    list: LazyListState,
    rows: List<ListItem>,
    moved: Moved?,
    uncovered: Dp,
) {
    // A move made before this screen was (a rotation) has been shown
    var done by remember { mutableIntStateOf(moved?.n ?: 0) }
    val latest by rememberUpdatedState(rows)
    val spare by rememberUpdatedState(with(LocalDensity.current) { uncovered.roundToPx() })
    if (moved == null || moved.n == done) return
    LaunchedEffect(moved.n) {
        fun at() = latest.indexOfFirst { it.id == moved.itemId }
        withTimeoutOrNull(SHOWN_MS) { snapshotFlow { at() }.first { it == moved.position - 1 } }
        withFrameNanos {} // the list has then been laid out with the row in its new place
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == moved.itemId }
        val end = info.viewportEndOffset - info.afterContentPadding + spare
        val to = at()
        // Rows can move only where nothing scrolls above them, so a row's index is its index in the lazy list
        if (row != null && row.offset >= 0 && row.offset + row.size > end) {
            // A row cut at the bottom only, as after a drop there, is cleared of it, not taken to the top of the list;
            // one taller than the list is shown from its top
            list.scrollBy(minOf(row.offset + row.size - end, row.offset).toFloat())
        } else if ((row == null || row.offset < 0) && to >= 0) {
            list.scrollToItem(to)
        }
        done = moved.n
    }
}

private const val SAID_MS = 5_000L
private const val SHOWN_MS = 1_000L
private const val UNSEEN = '\u200B'

/**
 * The handle at the end of a row in My order (wireframes 75 to 78): a tap opens the menu of the [moves] that are
 * possible. It is one button around its icon, with a margin at each side and as high as [modifier] makes it, so that a
 * finger beside the icon does not edit the item instead (issue #1892); a drag can start anywhere on it too. Its icon is
 * in the primary colour while the menu is open or the row is [held].
 */
@Composable
internal fun MoveHandle(
    item: ListItem,
    moves: List<MoveStep>,
    onMove: (MoveStep) -> Unit,
    modifier: Modifier = Modifier,
    held: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    val name = stringResource(R.string.open_list_move_handle, item.name)
    Box(
        modifier
            .clickable(role = Role.Button) { open = true }
            .semantics { contentDescription = name }
            .padding(horizontal = Spacing.s),
        contentAlignment = Alignment.Center,
    ) {
        // The menu is placed by the icon's square, not by the whole button
        Box(Modifier.size(Sizes.minTouchTarget), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_drag_indicator),
                null,
                tint =
                    if (open || held) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DropdownMenu(open, { open = false }) {
                moves.forEach { step ->
                    val (text, icon) = step.entry
                    DropdownMenuItem(
                        { Text(stringResource(text)) },
                        onClick = {
                            open = false
                            onMove(step)
                        },
                        leadingIcon = { Icon(painterResource(icon), null) },
                    )
                }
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
        Surface { MoveHandle(PREVIEW_ITEM, MoveStep.entries, {}) }
    }
}

private val PREVIEW_ITEM = ListItem("m", "Milk", false, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u")
