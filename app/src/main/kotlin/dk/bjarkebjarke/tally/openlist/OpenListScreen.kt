package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.StayAtTop
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.BottomBar
import dk.bjarkebjarke.tally.connectivity.BringingClearOfBar
import dk.bjarkebjarke.tally.connectivity.WithOfflineBarRoom
import dk.bjarkebjarke.tally.connectivity.scrollingClearOfBar
import dk.bjarkebjarke.tally.connectivity.underBar
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.MoveStep
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import java.time.Instant

/** The open list's item column; tests scroll it by this tag. */
const val OPEN_LIST_ITEMS_TAG = "open_list_items"

/**
 * The open list (ITEM-04, ITEM-05; wireframes 05 and 22, M2-31.2): the list's name, its type, "n of m" and Private
 * or Shared by, fixed above the rows, and the rows of [state] in the order given. A box ticks through [onSetHave]
 * without opening the item; a tap on the rest of the row is [onEditItem]. While [state] is not loaded the top bar has
 * [listName] (M2-384), and offline a list this phone does not hold says so (M2-116),
 * or else, once [fetching], that its items are being fetched (M2-384.1). The item sheets (M2-32) are another task. An
 * empty list shows wireframe 13 (M2-31.3), and a filter that hides every item says why the list shows nothing
 * (M2-170). A [notice] is a snackbar (wireframe 09): a remove's stays with its Undo ([onUndo]) until acted on or
 * dismissed ([onDismissNotice], OQ-39); the SYNC-02 messages go by themselves. [banner] shows the offline or waiting
 * bar over the bottom of the list, which keeps its height and has that bar's room under its last row at all times
 * (SYNC-01, M2-412.1). The menu pins or unpins through [onPin] and archives or brings back through
 * [onArchive].
 * The two buttons at the end of the chip row are Undo and Redo ([onStep]; M3-05), none on a read-only list.
 * A handle's menu or a row's action moves a row through [onMove] (ITEM-08.5); [moved] is then said and kept in view.
 * A handle also drags its row through [drag] (ITEM-08.4); while the row of [held] is under a finger, Add item is
 * hidden.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenListScreen(
    state: OpenListUiState,
    onBack: () -> Unit,
    onSetHave: (String, Boolean) -> Unit,
    onEditItem: (String) -> Unit,
    onAddItem: () -> Unit,
    onFilter: (ItemFilter) -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String, Int) -> Unit,
    onShare: ((ShareKind, String) -> Unit)?,
    onPin: (Boolean) -> Unit,
    onArchive: (Boolean) -> Unit,
    onUndo: () -> Unit,
    onDismissNotice: () -> Unit,
    onStep: (redo: Boolean) -> Unit,
    onSort: () -> Unit,
    onMove: (String, MoveStep) -> Unit,
    modifier: Modifier = Modifier,
    banner: BannerState = BannerState.None,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    notice: OpenListNotice? = null,
    listName: String? = null,
    fetching: Boolean = false,
    moved: Moved? = null,
    held: String? = null,
    drag: DragCallbacks = DragCallbacks(),
) {
    val loaded = state as? OpenListUiState.Loaded
    // Its own host: an Undo that stays must not hold up the messages of the shared one (R2-01)
    val notices = remember { SnackbarHostState() }
    // The home the screen leaves to says that the list is gone
    NoticeSnackbar(notices, notice.takeIf { it != OpenListNotice.ListGone }, onUndo, onDismissNotice)
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        titleOf(state, listName),
                        Modifier.semantics { heading() },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.open_list_back))
                    }
                },
                actions = { loaded?.let { ListMenu(it, onRename, onDelete, onShare, onPin, onArchive, onSort) } },
            )
        },
        snackbarHost = { SnackbarHosts(snackbar, notices) },
        bottomBar = { BottomBar(banner) },
        floatingActionButton = {
            if (loaded != null && !loaded.readOnly && held == null) {
                ExtendedFloatingActionButton(onAddItem) {
                    Icon(painterResource(R.drawable.ic_add), null)
                    Spacer(Modifier.width(Spacing.s))
                    Text(stringResource(R.string.open_list_add_item))
                }
            }
        },
    ) { padding ->
        // The bar lies over the list, which keeps the height it has without one
        // inside the padding, so that the room is measured at the width the bar has, inside the side insets
        WithOfflineBarRoom(Modifier.fillMaxSize().underBar(padding)) { room ->
            val area = Modifier.fillMaxSize()
            if (loaded == null) {
                NotShownYet(state, banner, area, fetching, room)
            } else {
                AnnouncingColumn(moved, area) {
                    // On a read-only list with items the update prompt scrolls away with the rows, or they get
                    // almost no room with large text or sideways (issue #1207, A-10). The chips stay in that
                    // LazyColumn when a filter leaves no rows, so a focused chip is not composed anew
                    val scrolls = loaded.readOnly && !loaded.empty
                    if (!scrolls) {
                        if (loaded.readOnly) ReadOnlyPrompt()
                        // The summary stays above the rows (wireframes 05 and 22): they do not scroll.
                        // Painted above the rows: a row cut by the scroll must not claim the chip's touch area in the
                        // accessibility tree (M2-62, TouchTargetSizeCheck on the chip after a scroll).
                        Header(loaded, onFilter, onStep, Modifier.zIndex(1f))
                    }
                    val top: LazyListScope.() -> Unit = {
                        promptAndHeader {
                            val opaque = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                            Header(loaded, onFilter, onStep, opaque)
                        }
                    }
                    val rows = remember(onSetHave, onEditItem, onMove) { RowActions(onSetHave, onEditItem, onMove) }
                    Body(loaded, rows, moved, room, banner, Modifier.weight(1f), top.takeIf { scrolls }, held, drag)
                }
            }
        }
    }
}

/** Under the summary: the rows, or why there are none (wireframes 05, 13 and 22; M2-170). */
@Composable
private fun Body(
    loaded: OpenListUiState.Loaded,
    actions: RowActions,
    moved: Moved?,
    room: Dp,
    banner: BannerState,
    modifier: Modifier = Modifier,
    top: (LazyListScope.() -> Unit)? = null,
    held: String? = null,
    drag: DragCallbacks = DragCallbacks(),
) {
    val none = if (loaded.filter == ItemFilter.HAVE) R.string.open_list_have_none else R.string.open_list_have_all
    if (loaded.empty) {
        EmptyList(loaded.kind, loaded.readOnly, room, modifier)
    } else if (loaded.rows.isEmpty() && top == null) {
        Message(none, modifier, room)
    } else {
        // At most this much of the list is under the bar now
        val covered = room.takeIf { banner != BannerState.None }
        val list = rememberLazyListState()
        ShowNewPrompt(list, top != null)
        StayAtTop(list, loaded.rows.firstOrNull()?.id)
        if (top != null) BringNoneIntoView(list, loaded.rows.isEmpty(), loaded.filter, covered)
        KeepMovedInView(list, loaded.rows, moved, room.takeIf { banner == BannerState.None })
        val pin = remember { MovedPin() }
        val position = rememberDragPosition(list, loaded.rows, held, drag, covered)
        val movable = loaded.hand != null
        BringingClearOfBar(covered) {
            LazyColumn(
                modifier.fillMaxWidth().testTag(OPEN_LIST_ITEMS_TAG),
                state = list,
                contentPadding = PaddingValues(bottom = Sizes.fab * 2 + room),
                // Else a finger that rests sends moves the handle does not take, and the list scrolls with them
                userScrollEnabled = held == null,
            ) {
                top?.invoke(this)
                if (loaded.rows.isEmpty()) item(NONE_KEY) { Message(none) }
                itemsIndexed(loaded.rows, key = { _, row -> row.id }) { at, row ->
                    // The only row has nowhere to move to, so it gets no handle (ITEM-08.5)
                    val moves = Offered(movable && at > 0, movable && at < loaded.rows.lastIndex)
                    val collection = loaded.kind == ListKind.COLLECTION
                    val dragged = Modifier.draggedRow(this, row.id, held, position)
                    ItemRow(
                        row,
                        collection,
                        !loaded.readOnly,
                        moves,
                        actions,
                        pin,
                        position,
                        drag,
                        row.id == held,
                        dragged,
                    )
                }
            }
        }
    }
}

/**
 * The list's menu (wireframes 10, 72): Pin or Unpin (LIST-05), Archive or Bring back (LIST-06), Sort order (ITEM-08),
 * rename, Share (disabled with the reason while in no household, OQ-20) or, for the creator of a shared list, Stop
 * sharing (VIS-04; never offered to others), both off without [onShare], and delete. A read-only list has the first
 * two alone, as they write nothing to it (LIST-01.8).
 */
@Composable
private fun ListMenu(
    list: OpenListUiState.Loaded,
    onRename: (String) -> Unit,
    onDelete: (String, Int) -> Unit,
    onShare: ((ShareKind, String) -> Unit)?,
    onPin: (Boolean) -> Unit,
    onArchive: (Boolean) -> Unit,
    onSort: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.open_list_menu))
        }
        DropdownMenu(open, { open = false }) {
            MarkEntries(list.pinned, list.archived, { open = false }, onPin, onArchive)
            if (list.readOnly) return@DropdownMenu
            SortOrderEntry(list.kind, list.sort) {
                open = false
                onSort()
            }
            DropdownMenuItem(
                { Text(stringResource(R.string.open_list_rename)) },
                onClick = {
                    open = false
                    onRename(list.name)
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), null) },
            )
            ShareEntries(list, onShare != null) {
                open = false
                onShare?.invoke(it, list.household.orEmpty())
            }
            DropdownMenuItem(
                { Text(stringResource(R.string.open_list_delete), color = MaterialTheme.colorScheme.error) },
                onClick = {
                    open = false
                    onDelete(list.name, list.progress.total)
                },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_delete), null, tint = MaterialTheme.colorScheme.error)
                },
            )
        }
    }
}

/**
 * Share, or Stop sharing for the creator of a shared list; [onChoose] gets the kind (the menu closes there). Neither is
 * [enabled] while one of the list is on its way (M2-335.1).
 */
@Composable
private fun ShareEntries(
    list: OpenListUiState.Loaded,
    enabled: Boolean,
    onChoose: (ShareKind) -> Unit,
) {
    Column {
        val shared = list.sharing is Sharing.Shared
        if (list.mine && !shared) {
            val none = list.household == null
            DropdownMenuItem(
                {
                    Column {
                        Text(stringResource(R.string.open_list_share))
                        if (none) {
                            Text(
                                stringResource(R.string.open_list_need_household),
                                // Not faded with the disabled entry: the only reason Share is off must stay readable.
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                onClick = {
                    onChoose(ShareKind.Share)
                },
                enabled = enabled && !none,
                leadingIcon = { Icon(painterResource(R.drawable.ic_group), null) },
            )
        }
        if (list.mine && shared) {
            DropdownMenuItem(
                { Text(stringResource(R.string.open_list_stop_sharing)) },
                onClick = {
                    onChoose(ShareKind.Stop)
                },
                enabled = enabled,
                leadingIcon = { Icon(painterResource(R.drawable.ic_lock), null) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(
    state: OpenListUiState.Loaded,
    onFilter: (ItemFilter) -> Unit,
    onStep: (redo: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(start = Spacing.l, end = Spacing.l, bottom = Spacing.s)) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        val style = MaterialTheme.typography.bodyLarge
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val collection = state.kind == ListKind.COLLECTION
            SummaryPart(
                if (collection) R.drawable.ic_collections else R.drawable.ic_list,
                stringResource(if (collection) R.string.new_list_collection else R.string.new_list_plain),
                color,
                style,
            )
            Dot(color, style)
            Text(
                if (state.empty) {
                    stringResource(R.string.open_list_no_items)
                } else {
                    stringResource(R.string.lists_progress, state.progress.have, state.progress.total)
                },
                color = color,
                style = style,
            )
            Dot(color, style)
            val shared = state.sharing as? Sharing.Shared
            val by = shared?.by
            SummaryPart(
                if (shared == null) R.drawable.ic_lock else R.drawable.ic_group,
                when {
                    shared == null -> stringResource(R.string.lists_private)
                    by == null -> stringResource(R.string.lists_shared)
                    else -> stringResource(R.string.lists_shared_by, by)
                },
                color,
                style,
            )
        }
        // Undo and Redo end the chip row, or take a line of their own at a large font; an empty list keeps them
        if (state.empty && state.readOnly) return@Column
        FlowRow(Modifier.fillMaxWidth().padding(top = Spacing.s), itemVerticalAlignment = Alignment.CenterVertically) {
            if (!state.empty) ItemFilterChips(state.filter, onFilter)
            if (!state.readOnly) StepButtons(state.steps, onStep, Modifier.weight(1f))
        }
    }
}

/** Wireframe 13: the list has no items; a collection also says years can come now or later. */
@Composable
private fun EmptyList(
    kind: ListKind,
    readOnly: Boolean,
    room: Dp,
    modifier: Modifier = Modifier,
) {
    // scrolls, with the room under it the rows have, so the text stays reachable at 200 % (M2-75, R2-03)
    Column(
        modifier
            .fillMaxWidth()
            .scrollingClearOfBar(room)
            .padding(start = Spacing.xxl, end = Spacing.xxl, top = Spacing.xl, bottom = Sizes.fab * 2),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            Modifier.padding(bottom = Spacing.s).size(EmptyStateBubble),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_playlist_add), null, Modifier.size(EmptyStateIcon))
            }
        }
        Text(
            stringResource(R.string.open_list_empty_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        // A read-only list has no way to add: it keeps the title and the update prompt above says why (R1-01)
        if (!readOnly) {
            val body =
                if (kind == ListKind.COLLECTION) {
                    R.string.open_list_empty_body_collection
                } else {
                    R.string.open_list_empty_body_plain
                }
            Text(
                stringResource(body),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * One line in the middle of the space under the summary. It takes the place of the rows (or of the list not shown yet),
 * so TalkBack is told. With the [room] of the Offline bar, in a space of its own, it stands where it is without the bar
 * and scrolls clear of it.
 */
@Composable
internal fun Message(
    text: Int,
    modifier: Modifier = Modifier,
    room: Dp? = null,
) {
    val box = modifier.fillMaxWidth().scrollingClearOfBar(room, under = Spacing.xl)
    Box(box.padding(Spacing.xl), contentAlignment = Alignment.Center) {
        Text(
            stringResource(text),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ItemRow(
    item: ListItem,
    showYears: Boolean,
    editable: Boolean,
    moves: Offered,
    actions: RowActions,
    pin: MovedPin,
    position: DragPosition,
    drag: DragCallbacks,
    held: Boolean,
    modifier: Modifier = Modifier,
) {
    val container = LocalPinnableContainer.current
    val move: (MoveStep) -> Unit = {
        pin.hold(container)
        actions.onMove(item.id, it)
    }
    val label = stringResource(R.string.open_list_have_it, item.name)
    // The handle takes the end of the row: its whole height, and the space around the icon (issue #1892). The row and
    // the name then leave their end padding to the handle's own, or the icon and the name's wrapping would move
    val handled = moves.steps.isNotEmpty()
    val end = if (handled) Modifier else Modifier.padding(end = Spacing.s)
    // Pinned, so the row under the finger stays composed wherever the drag takes it
    val finger = position.finger(item.id, drag) { pin.hold(container) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.listRowMin)
            // Only for the handle to fill the height: a row without one is not measured twice
            .then(if (handled) Modifier.height(IntrinsicSize.Min) else Modifier)
            .clickable(
                enabled = editable,
                onClickLabel = stringResource(R.string.open_list_edit),
            ) { actions.onEditItem(item.id) }
            .moveActions(moves.steps, move)
            .padding(start = Spacing.s)
            .then(end),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            item.have,
            { actions.onSetHave(item.id, it) },
            Modifier.semantics { contentDescription = label },
            enabled = editable,
        )
        Column(Modifier.weight(1f).padding(start = Spacing.s, top = Spacing.s, bottom = Spacing.s).then(end)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge)
            val years = if (showYears) yearsOf(item) else null
            if (years != null) {
                Text(
                    years,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (handled) {
            MoveHandle(item, moves.steps, move, Modifier.fillMaxHeight().dragged(finger), held)
        }
    }
}

/** "1985 · Re-released 2015", each part only if set; null when neither is. */
@Composable
@ReadOnlyComposable
private fun yearsOf(item: ListItem): String? {
    val parts =
        listOfNotNull(
            item.releaseYear?.toString(),
            item.reReleaseYear?.let { stringResource(R.string.open_list_re_released, it.toString()) },
        )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" \u00B7 ")
}

private const val PREVIEW_HAVE = 12
private const val PREVIEW_TOTAL = 30

private fun sample(
    id: String,
    name: String,
    have: Boolean,
    year: Int?,
    re: Int? = null,
) = ListItem(id, name, have, year, re, "u", Instant.EPOCH, Instant.EPOCH, "u")

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun OpenListScreenPreview() {
    val rows =
        listOf(
            sample("a", "Bell", true, 1984),
            sample("b", "Star", true, 1985, 2015),
            sample("c", "Heart", false, 1986),
            sample("d", "Angel with trumpet and two small stars, gold-plated", true, 1989),
        )
    TallyTheme {
        OpenListScreen(
            OpenListUiState.Loaded(
                "Christmas mobiles",
                ListKind.COLLECTION,
                Progress(PREVIEW_HAVE, PREVIEW_TOTAL),
                Sharing.Shared("Anna"),
                rows,
                ItemFilter.ALL,
                false,
            ),
            onBack = {},
            onSetHave = { _, _ -> },
            onEditItem = {},
            onAddItem = {},
            onFilter = {},
            onRename = {},
            onDelete = { _, _ -> },
            onShare = { _, _ -> },
            onPin = {},
            onArchive = {},
            onUndo = {},
            onDismissNotice = {},
            onStep = {},
            onSort = {},
            onMove = { _, _ -> },
        )
    }
}
