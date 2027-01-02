package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.MAX_ARCHIVED
import dk.bjarkebjarke.tally.domain.list.MAX_PINS

/**
 * [notice] as a snackbar of [snackbar] (wireframe 09, ITEM-03.1, SYNC-02). A removed item stays with its Undo until
 * acted on or dismissed (OQ-39); the other messages go by themselves. [onDismiss] clears the notice once it is over.
 * The home shows its messages with it too ([HomeNotice], M2-128), where [key] tells two equal ones apart.
 */
@Composable
internal fun NoticeSnackbar(
    snackbar: SnackbarHostState,
    notice: OpenListNotice?,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    key: Any? = notice,
) {
    val names = mutableListOf<String>()
    // Each name is put in as a mark, so that [NoticeMessage] can shorten it and leave the app's words.
    val mark = { name: String ->
        names.add(name)
        nameMark(names.lastIndex)
    }
    val template =
        when (notice) {
            is OpenListNotice.Removed -> {
                stringResource(R.string.open_list_item_removed, mark(notice.item.name))
            }

            OpenListNotice.ItemRemoved -> {
                stringResource(R.string.open_list_item_gone)
            }

            is OpenListNotice.Named -> {
                namedText(notice, mark)
            }

            is OpenListNotice.Here -> {
                hereText(notice, mark)
            }

            OpenListNotice.ListFull -> {
                stringResource(R.string.item_sheet_full)
            }

            is OpenListNotice.Counted -> {
                countedText(notice)
            }

            is OpenListNotice.Unsaved -> {
                unsavedText(notice)
            }

            OpenListNotice.ListGone -> {
                stringResource(R.string.open_list_gone)
            }

            null -> {
                null
            }
        }
    val message = template?.let { NoticeMessage(it, names, aboutRemoval = notice.isAboutRemoval()) }
    val undo = stringResource(R.string.open_list_undo)
    val undone by rememberUpdatedState(onUndo)
    val dismissed by rememberUpdatedState(onDismiss)
    LaunchedEffect(key, message) {
        if (message == null) return@LaunchedEffect
        val removed = notice is OpenListNotice.Removed
        val result =
            snackbar.showSnackbar(
                NoticeVisuals(
                    message,
                    actionLabel = undo.takeIf { removed },
                    withDismissAction = removed,
                    duration = if (removed) SnackbarDuration.Indefinite else SnackbarDuration.Short,
                ),
            )
        if (result == SnackbarResult.ActionPerformed) undone() else dismissed()
    }
}

private fun OpenListNotice?.isAboutRemoval() = this is OpenListNotice.Removed || this is OpenListNotice.ItemRemovedFrom

@Composable
@ReadOnlyComposable
private fun unsavedText(notice: OpenListNotice.Unsaved): String =
    when (notice) {
        OpenListNotice.ChangesLost -> stringResource(R.string.open_list_changes_lost)
        OpenListNotice.OutOfStorage -> stringResource(R.string.open_list_out_of_storage)
    }

@Composable
@ReadOnlyComposable
private fun countedText(notice: OpenListNotice.Counted): String {
    val plural =
        when (notice) {
            is OpenListNotice.ItemsNotAdded -> R.plurals.open_list_items_not_added
            is OpenListNotice.ChangesDropped -> R.plurals.open_list_changes_dropped
        }
    return pluralStringResource(plural, notice.count, notice.count)
}

@Composable
@ReadOnlyComposable
private fun namedText(
    notice: OpenListNotice.Named,
    name: (String) -> String,
): String =
    when (notice) {
        is OpenListNotice.ItemRemovedFrom -> {
            stringResource(R.string.home_item_removed_from, name(notice.item), name(notice.list))
        }

        is OpenListNotice.MoreItemsRemoved -> {
            pluralStringResource(R.plurals.home_more_items_removed, notice.count, notice.count, name(notice.list))
        }

        is OpenListNotice.ListArchived -> {
            stringResource(R.string.home_list_archived, name(notice.list))
        }

        is OpenListNotice.NamedListFull -> {
            stringResource(R.string.home_list_full, name(notice.list))
        }

        is OpenListNotice.ItemsNotAddedTo -> {
            pluralStringResource(R.plurals.home_items_not_added, notice.count, notice.count, name(notice.list))
        }

        is OpenListNotice.NotStepped -> {
            notSteppedText(name(notice.step.name), notice.step.redo)
        }

        OpenListNotice.NeedsConnection -> {
            stringResource(R.string.needs_connection)
        }

        OpenListNotice.SharingFailed -> {
            stringResource(R.string.share_list_failed)
        }
    }

@Composable
@ReadOnlyComposable
private fun hereText(
    notice: OpenListNotice.Here,
    name: (String) -> String,
): String? =
    when (notice) {
        is OpenListNotice.OfPin -> pinText(notice)
        is OpenListNotice.OfArchive -> archiveText(notice)
        is OpenListNotice.OfOrder -> orderText(notice)
        is OpenListNotice.Stepped -> stepText(notice, name)
    }

@Composable
@ReadOnlyComposable
private fun pinText(notice: OpenListNotice.OfPin): String =
    when (notice) {
        OpenListNotice.Pinned -> stringResource(R.string.open_list_pinned)
        OpenListNotice.Unpinned -> stringResource(R.string.open_list_unpinned)
        OpenListNotice.PinsFull -> pluralStringResource(R.plurals.open_list_pins_full, MAX_PINS, MAX_PINS)
    }

@Composable
@ReadOnlyComposable
private fun archiveText(notice: OpenListNotice.OfArchive): String =
    when (notice) {
        OpenListNotice.BroughtBack -> {
            stringResource(R.string.open_list_brought_back)
        }

        OpenListNotice.ArchiveFull -> {
            pluralStringResource(R.plurals.open_list_archive_full, MAX_ARCHIVED, MAX_ARCHIVED)
        }
    }

@Composable
@ReadOnlyComposable
private fun orderText(notice: OpenListNotice.OfOrder): String =
    when (notice) {
        OpenListNotice.MyOrderForAll -> stringResource(R.string.sort_order_for_all)
        OpenListNotice.OrderNeedsConnection -> stringResource(R.string.sort_order_needs_connection)
    }

/** The open list's two snackbar hosts: [shared], for the share messages, and [notices], for [NoticeSnackbar]. */
@Composable
internal fun SnackbarHosts(
    shared: SnackbarHostState,
    notices: SnackbarHostState,
) {
    Column {
        SnackbarHost(shared)
        NoticeSnackbarHost(notices)
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NoticeSnackbarPreview() {
    TallyTheme {
        Surface {
            // The message itself: [NoticeSnackbar] shows it from an effect, after the one frame a preview draws.
            Snackbar { Text(stringResource(R.string.open_list_item_gone)) }
        }
    }
}
