package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.connectivity.WaitAnnouncement
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.itemsheet.ItemSheetTarget
import dk.bjarkebjarke.tally.itemsheet.ItemSheetUiState
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.rememberConfigurationChange

/**
 * The open list of [id] (ITEM-04, ITEM-05; M2-31): [model] opens it (filter off, last-opened stamped once, M2-26), and
 * a list that is gone or no longer readable is left through [onBack] (SYNC-02), as the arrow is, and one archived from
 * its menu through [onShowLists] (LIST-06.1). [sheet] holds the add and edit item sheets (M2-32): Add item opens the
 * add sheet for the list's kind, a row tap the edit sheet with the item as the loaded rows held it; the sheet gets all
 * the list's items, and closes when the list is gone. [onRename]
 * gets the list's name when the menu's "Rename list" is chosen (LIST-03, M2-30.2); [onDelete] gets its name and
 * item count when "Delete list" is (LIST-04, M2-30.3). [banner] shows the offline or waiting bar (SYNC-01).
 * [onShare] gets the choice of Share or Stop sharing and the household's name (VIS-02, VIS-04, M2-34); [snackbar] is
 * where the share confirmation's messages show. Null [onShare]: one is on its way.
 * While [transitionRunning] (the open animation, M2-92, #956) the items
 * keep the order they were shown in when the animation started (M2-94.6, OrderHold): the cache's and the server's
 * snapshots follow each other, and a re-order must not show during the animation; an item's name or have shows at once,
 * an added item shows last and a removed one leaves at once, and the server's order applies once it has finished.
 * [covered]: a dialog of the caller is over the list. [listName]: what the Lists screen calls it, for the top bar
 * until the list is read (M2-384). [sharingFailed] says that a change of sharing failed: it gets who the list is shared
 * with, null until it is read, and whether a dialog or a sheet is over it.
 */
@Composable
fun OpenListRoute(
    model: OpenListViewModel,
    id: String,
    sheet: ItemSheetViewModel,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String, Int) -> Unit,
    onShare: ((ShareKind, String) -> Unit)?,
    banner: BannerState = BannerState.None,
    transitionRunning: Boolean = false,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    covered: Boolean = false,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
    onShowLists: () -> Unit = onBack,
    listName: String? = null,
    waitAnnouncement: WaitAnnouncement? = null,
    sharingFailed: @Composable (now: Sharing?, over: Boolean) -> Unit = { _, _ -> },
) {
    val state by model.uiState.collectAsStateWithLifecycle()
    val dragging by model.dragging.collectAsStateWithLifecycle()
    // Open with the route, close when it leaves: the next open does not start from this one's state. A configuration
    // change (rotation, theme, language) recreates the route over the same model: it keeps the list, the filter and the
    // listener, and does not stamp the time again.
    val changing by rememberUpdatedState(changingConfigurations)
    DisposableEffect(model, sheet, id) {
        if (!model.shows(id)) model.open(id)
        onDispose {
            if (!changing()) {
                model.close()
                sheet.close() // the next open does not start with this list's sheet
            }
        }
    }
    LeaveWhenOver(state, onBack, onShowLists)
    val sheetState by sheet.uiState.collectAsStateWithLifecycle()
    val loaded = state as? OpenListUiState.Loaded
    SideEffect { loaded?.let { sheet.listItems(it.items) } }
    // Only a list that is gone takes its sheet with it: a sheet restored while the list is still being read is kept.
    SideEffect { if (state == OpenListUiState.Gone) sheet.close() }
    val sorting = rememberSorting(id, state)
    val over = sheetState.target != null || covered || sorting.value
    val notice = noticeToShow(model, over)
    // while another list still fades out, the state can be that one's
    sharingFailed(loaded?.sharing?.takeIf { model.shows(id) }, over)
    OpenListScreen(
        heldOpenItems(dragging?.shown ?: state, transitionRunning),
        held = dragging?.held,
        drag = DragCallbacks(model::lift, model::dragTo, model::drop, model::cancelDrag),
        notice = notice,
        onUndo = model::undo,
        onStep = model::step,
        onDismissNotice = { model.dismissNotice(notice) },
        listName = listName,
        fetching = fetchingDue(model.fetchingWait),
        onBack = onBack,
        onSetHave = model::setHave,
        onEditItem = lastingEdit(id, sheet, loaded),
        onAddItem = { loaded?.let { sheet.openAdd(id, it.kind, it.items) } },
        onFilter = model::setFilter,
        onRename = onRename,
        onDelete = onDelete,
        banner = banner,
        waitAnnouncement = waitAnnouncement,
        onShare = onShare,
        onPin = model::setPinned,
        onArchive = model::setArchived,
        onSort = { sorting.value = true },
        snackbar = snackbar,
        onMove = model::move,
        moved = model.moved.collectAsStateWithLifecycle().value,
    )
    SortOrderRoute(sorting.value, loaded, { sorting.value = false }, model::chooseOrder)
    ItemSheetRoute(sheetState, sheetCalls(sheetState, sheet, model))
}

/** The model's message, but a message of a loss waits while [over]: it would run out unseen, and is not said again. */
@Composable
private fun noticeToShow(
    model: OpenListViewModel,
    over: Boolean,
): OpenListNotice? {
    val latest by model.notice.collectAsStateWithLifecycle()
    return latest.takeIf { !over || it is OpenListNotice.Removed || it is OpenListNotice.Here }
}

/** Leaves the list that is gone or was archived from its menu. */
@Composable
private fun LeaveWhenOver(
    state: OpenListUiState,
    onBack: () -> Unit,
    onShowLists: () -> Unit,
) {
    // Leaving twice is harmless (Back and [onShowLists] only clear what is open); a stable state does not recompose.
    if (state == OpenListUiState.Gone) SideEffect(onBack)
    if (state == OpenListUiState.Archived) SideEffect(onShowLists)
}

/** One edit action for as long as the list and its sheet are the same: a new one would draw every row again. */
@Composable
private fun lastingEdit(
    id: String,
    sheet: ItemSheetViewModel,
    loaded: OpenListUiState.Loaded?,
): (String) -> Unit {
    val current by rememberUpdatedState(loaded)
    return remember(sheet, id) {
        { itemId ->
            current?.let { list ->
                list.items.firstOrNull { it.id == itemId }?.let { sheet.openEdit(id, list.kind, it, list.items) }
            }
        }
    }
}

/** What the add and edit sheets over the list ask (M2-32). */
private fun sheetCalls(
    sheetState: ItemSheetUiState,
    sheet: ItemSheetViewModel,
    model: OpenListViewModel,
) = ItemSheetCallbacks(
    sheet::setName,
    sheet::setReleaseYear,
    sheet::setReReleaseYear,
    sheet::setHave,
    { sheet.add(model::showAdded) },
    sheet::save,
    sheet::close,
) {
    // Gone at once (ITEM-03.1): the sheet closes and the model deletes the item the sheet was opened for.
    (sheetState.target as? ItemSheetTarget.Edit)?.let { model.remove(it.opened.id) }
    sheet.close()
}
