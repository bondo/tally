package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Sharing

const val SORT_ORDER_DIALOG_TAG = "sort_order_dialog"
const val SORT_ORDER_MARK_TAG = "sort_order_mark"
const val SORT_ORDER_TITLE_TAG = "sort_order_title"

/** Chooses the order of the list shown (ITEM-08.2, ITEM-08.3). */
fun OpenListViewModel.chooseOrder(order: ItemOrder) {
    val shown = uiState.value as? OpenListUiState.Loaded ?: return
    val news = order == ItemOrder.HAND && shown.sort != order && shown.sharing != Sharing.Private
    mark(ListMark.Order(order, news))
}

/** What [order] is called on a list of [kind]: today's order goes by the list's type (ITEM-05). */
private fun labelOf(
    kind: ListKind,
    order: ItemOrder,
): Int =
    when {
        order == ItemOrder.HAND -> R.string.sort_order_mine
        kind == ListKind.COLLECTION -> R.string.sort_order_by_year
        else -> R.string.sort_order_by_name
    }

/** The list menu's "Sort order", with the current one under it (wireframe 72). */
@Composable
internal fun SortOrderEntry(
    kind: ListKind,
    current: ItemOrder,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        {
            Column {
                Text(stringResource(R.string.sort_order))
                Text(
                    stringResource(labelOf(kind, current)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        onClick = onClick,
        leadingIcon = { Icon(painterResource(R.drawable.ic_sort), null) },
    )
}

/** Whether the Sort order dialog is asked for over the list [id]; no longer once it is gone or read-only. */
@Composable
internal fun rememberSorting(
    id: String,
    state: OpenListUiState,
): MutableState<Boolean> {
    val sorting = rememberSaveable(id) { mutableStateOf(false) }
    val over = state == OpenListUiState.Gone || (state as? OpenListUiState.Loaded)?.readOnly == true
    SideEffect { if (over) sorting.value = false }
    return sorting
}

/** The dialog over [list] while [asked]: a choice or Cancel is [onDone]. */
@Composable
internal fun SortOrderRoute(
    asked: Boolean,
    list: OpenListUiState.Loaded?,
    onDone: () -> Unit,
    onChoose: (ItemOrder) -> Unit,
) {
    if (!asked || list == null || list.readOnly) return
    SortOrderDialog(
        list.kind,
        list.sort,
        list.sharing != Sharing.Private,
        onChoose = {
            onDone()
            onChoose(it)
        },
        onCancel = onDone,
    )
}

/**
 * Wireframes 73 and 86: today's order or My order, [current] marked. A tap chooses at once, also on the marked one,
 * which changes nothing but takes the place of a choice that still waits.
 */
@Composable
internal fun SortOrderDialog(
    kind: ListKind,
    current: ItemOrder,
    shared: Boolean,
    onChoose: (ItemOrder) -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(SORT_ORDER_DIALOG_TAG),
        title = { OneWordTitle(stringResource(R.string.sort_order)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Choice(labelOf(kind, ItemOrder.KIND), current == ItemOrder.KIND) { onChoose(ItemOrder.KIND) }
                Choice(
                    R.string.sort_order_mine,
                    current == ItemOrder.HAND,
                    note = R.string.sort_order_mine_note,
                ) { onChoose(ItemOrder.HAND) }
                if (shared) {
                    Text(
                        stringResource(R.string.sort_order_shared),
                        Modifier.padding(top = Spacing.m),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(onCancel) { Text(stringResource(R.string.share_list_cancel)) } },
    )
}

/** The title is one word in Danish: too wide for the dialog, it takes a smaller style, down to titleMedium. */
@Composable
private fun OneWordTitle(title: String) {
    val typography = MaterialTheme.typography
    val styles = listOf(LocalTextStyle.current, typography.titleLarge, typography.titleMedium)
    var step by remember(title, styles.first()) { mutableIntStateOf(0) }
    Text(
        title,
        Modifier.testTag(SORT_ORDER_TITLE_TAG).semantics { heading() },
        style = styles[step],
        onTextLayout = { if (step < styles.lastIndex && it.breaksAWord(title)) step++ },
    )
}

/** Whether a line but the last ends inside a word of [text]. */
private fun TextLayoutResult.breaksAWord(text: String): Boolean =
    (0 until lineCount - 1).any { !text[getLineEnd(it) - 1].isWhitespace() }

@Composable
private fun Choice(
    label: Int,
    selected: Boolean,
    note: Int? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.listRowMin)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = Spacing.xs)
            .wrapContentHeight(), // a one-line choice is in the middle of its row
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        val text = MaterialTheme.typography.bodyLarge
        // The text's line: at a large font it keeps its ratio to the font size, which grows less than sp
        val line = with(LocalDensity.current) { text.fontSize.toDp() * (text.lineHeight.value / text.fontSize.value) }
        RadioButton(selected, onClick = null, Modifier.height(line).testTag(SORT_ORDER_MARK_TAG))
        Column {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            if (note != null) Text(stringResource(note), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun SortOrderDialogPreview() {
    TallyTheme { SortOrderDialog(ListKind.PLAIN, ItemOrder.KIND, shared = true, onChoose = {}, onCancel = {}) }
}
