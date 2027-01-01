package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemStep

/** The message of flow.md 5.1 for [stepped]. */
@Composable
@ReadOnlyComposable
internal fun stepText(
    stepped: OpenListNotice.Stepped,
    name: (String) -> String,
): String? =
    when (val step = stepped.step) {
        is ItemStep.Done -> {
            if (stepped.redo) redoneText(step, name) else undoneText(step, name)
        }

        is ItemStep.ChangedSince -> {
            notSteppedText(name(step.name), stepped.redo)
        }

        is ItemStep.MovedSince -> {
            val since = if (stepped.redo) R.string.open_list_not_redone_moved else R.string.open_list_not_undone_moved
            stringResource(since, name(step.name))
        }

        is ItemStep.Skipped -> {
            val skipped = pluralStringResource(R.plurals.open_list_steps_skipped, step.count, step.count)
            stepText(stepped.copy(step = step.end), name)?.let { "$it\n$skipped" } ?: skipped
        }

        ItemStep.ListFull -> {
            stringResource(R.string.item_sheet_full)
        }

        // no message (ItemStep.said)
        ItemStep.ReadOnly, ItemStep.Nothing, ItemStep.Failed -> {
            null
        }
    }

/** Someone else changed the item [name], so my Undo or [redo] of it was not done. */
@Composable
@ReadOnlyComposable
internal fun notSteppedText(
    name: String,
    redo: Boolean,
): String = stringResource(if (redo) R.string.open_list_not_redone else R.string.open_list_not_undone, name)

/** [done]'s change is the one an Undo queued: the reverse of what it took back. */
@Composable
@ReadOnlyComposable
private fun undoneText(
    done: ItemStep.Done,
    name: (String) -> String,
): String =
    when (val change = done.change) {
        is HistoryChange.Remove -> {
            stringResource(R.string.open_list_undone_added, name(change.item.fields.name))
        }

        is HistoryChange.Add -> {
            stringResource(R.string.open_list_is_back, name(change.item.fields.name))
        }

        is HistoryChange.SetHave -> {
            val ticked = if (change.have) R.string.open_list_undone_unticked else R.string.open_list_undone_ticked
            stringResource(ticked, name(done.name))
        }

        is HistoryChange.Edit -> {
            if (change.fields == setOf(ItemField.Name)) {
                stringResource(R.string.open_list_undone_renamed, name(change.after.name), name(change.before.name))
            } else {
                stringResource(R.string.open_list_undone_changed, name(nameAfter(done, change)))
            }
        }

        is HistoryChange.Move -> {
            stringResource(R.string.open_list_undone_moved, name(done.name))
        }
    }

/** [done]'s change is the one a Redo queued. */
@Composable
@ReadOnlyComposable
private fun redoneText(
    done: ItemStep.Done,
    name: (String) -> String,
): String =
    when (val change = done.change) {
        is HistoryChange.Remove -> {
            stringResource(R.string.open_list_redone_removed, name(change.item.fields.name))
        }

        is HistoryChange.Add -> {
            stringResource(R.string.open_list_redone_added, name(change.item.fields.name))
        }

        is HistoryChange.SetHave -> {
            val ticked = if (change.have) R.string.open_list_redone_ticked else R.string.open_list_redone_unticked
            stringResource(ticked, name(done.name))
        }

        is HistoryChange.Edit -> {
            if (change.fields == setOf(ItemField.Name)) {
                stringResource(R.string.open_list_redone_renamed, name(change.before.name), name(change.after.name))
            } else {
                stringResource(R.string.open_list_redone_changed, name(nameAfter(done, change)))
            }
        }

        is HistoryChange.Move -> {
            stringResource(R.string.open_list_redone_moved, name(done.name))
        }
    }

/** The name the list shows after [change], whose names mean something only when the name is among its fields. */
private fun nameAfter(
    done: ItemStep.Done,
    change: HistoryChange.Edit,
) = if (ItemField.Name in change.fields) change.after.name else done.name
