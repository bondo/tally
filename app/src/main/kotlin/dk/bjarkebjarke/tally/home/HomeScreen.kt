package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.ScreenTitle
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.BottomBar
import dk.bjarkebjarke.tally.connectivity.BringingClearOfBar
import dk.bjarkebjarke.tally.connectivity.WaitingSign
import dk.bjarkebjarke.tally.connectivity.WithOfflineBarRoom
import dk.bjarkebjarke.tally.connectivity.underBar
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.NoticeSnackbar
import dk.bjarkebjarke.tally.openlist.NoticeSnackbarHost
import kotlin.math.roundToInt

/** M2-42: the startup measurement (M2-43) finds the home by it with uiautomator (ScriptTagsTest fixes it). */
const val HOME_TAG = "home"

/**
 * The Lists screen (LIST-01; wireframes 02 and 03, M2-29): the lists in [state] (nothing drawn while it loads), the
 * empty state of wireframe 02 when there are none (an error with a retry when they could not be read, M2-152), and
 * "Create list" ([actions]) either way; a tap on a row is
 * [onOpenList] with its id. The sort icon (LIST-01.6) offers Last opened and Name through [actions]. The top bar is
 * the M1 home's (Q1 A): the household icon (M1-19.3) opens the household screen through [onHousehold]; the avatar
 * (M1-123) shows [avatarInitial] and opens Account through [onAccount]; without an Account to open there is no avatar
 * button. While [state] is offline, the bar lies over the bottom of the screen, which has its room under the lists
 * at all times, so that nothing moves when it comes or goes (SYNC-01, M2-412.2.1), and while changes wait online the
 * top bar has [WaitingSign] (M2-412.3); a partial read
 * notice is the first of the rows (LIST-01.9). A [notice] is a snackbar (SYNC-02). With archived lists the last row is
 * "Archived" ([onOpenArchive], LIST-06.2), also when it is the only one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    actions: ListsActions,
    onOpenList: (String) -> Unit,
    onHousehold: () -> Unit,
    onOpenArchive: () -> Unit,
    modifier: Modifier = Modifier,
    state: ListsUiState = ListsUiState.Loaded(emptyList()),
    avatarInitial: String = "",
    onAccount: (() -> Unit)? = null,
    notice: HomeNotice? = null,
) {
    val accountDescription = stringResource(R.string.account_open)
    val snackbar = remember { SnackbarHostState() }
    NoticeSnackbar(snackbar, notice?.notice, {}, { notice?.onOver() }, key = notice)
    val banner = (state as? ListsUiState.Loaded)?.banner ?: BannerState.None
    Scaffold(
        modifier.testTag(HOME_TAG),
        snackbarHost = { NoticeSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { ScreenTitle(stringResource(R.string.lists_title)) },
                actions = {
                    WaitingSign(banner)
                    SortMenu(state as? ListsUiState.Loaded, actions)
                    IconButton(onHousehold) {
                        Icon(painterResource(R.drawable.ic_home), stringResource(R.string.home_household))
                    }
                    if (onAccount != null) {
                        IconButton(onAccount) {
                            Surface(
                                Modifier.size(Sizes.icon + Spacing.s).clearAndSetSemantics {
                                    contentDescription = accountDescription
                                },
                                CircleShape,
                                MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(avatarInitial, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = { BottomBar(banner) },
        floatingActionButton = {
            ExtendedFloatingActionButton(actions.onCreate) {
                Icon(painterResource(R.drawable.ic_add), null)
                Spacer(Modifier.width(Spacing.s))
                Text(stringResource(R.string.lists_create))
            }
        },
    ) { padding ->
        // The bar lies over the lists, which keep the height they have without one
        WithOfflineBarRoom(Modifier.fillMaxSize().underBar(padding)) { room ->
            BringingClearOfBar(room.takeIf { banner == BannerState.Offline }) {
                Column(Modifier.fillMaxSize()) {
                    (state as? ListsUiState.Loaded)?.let { ListsHeader(it, actions.onShowType) }
                    Box(Modifier.weight(1f)) {
                        if (state is ListsUiState.Loaded) {
                            Lists(state, actions, onOpenList, onOpenArchive, room)
                        }
                    }
                }
            }
        }
    }
}

/** Under the header: the rows, or why there are none; [room] is the Offline bar's. */
@Composable
private fun Lists(
    state: ListsUiState.Loaded,
    actions: ListsActions,
    onOpenList: (String) -> Unit,
    onOpenArchive: () -> Unit,
    room: Dp,
) {
    when {
        state.rows.isNotEmpty() -> Rows(state, actions, onOpenList, onOpenArchive, room)
        state.failed && state.archived.isEmpty() -> UnreadLists(actions.onRetry, under = room)
        state.failed || state.allHidden -> HiddenLists(state, actions, onOpenArchive, room)
        state.archived.isNotEmpty() -> Rows(state, actions, onOpenList, onOpenArchive, room)
        else -> NoLists(state.notOnPhone, room)
    }
}

/** The sort and filter icon and menu: the orders (LIST-01.6), then the types (LIST-07), the current ones marked. */
@Composable
private fun SortMenu(
    state: ListsUiState.Loaded?,
    actions: ListsActions,
) {
    val current = state?.sort ?: ListSort.LAST_OPENED
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) {
        Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.lists_sort))
    }
    DropdownMenu(open, { open = false }) {
        ListSort.entries.forEach { sort ->
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (sort == ListSort.NAME) R.string.lists_sort_name else R.string.lists_sort_last_opened,
                        ),
                    )
                },
                onClick = {
                    open = false
                    actions.onSort(sort)
                },
                modifier = Modifier.semantics { selected = sort == current },
                trailingIcon = {
                    if (sort == current) Icon(painterResource(R.drawable.ic_check), null)
                },
            )
        }
        ListTypeMenuGroup(state?.type ?: ListTypeFilter.ALL) {
            open = false
            actions.onShowType(it)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListRowCard(
    row: ListRow,
    onClick: () -> Unit,
) {
    Surface(
        onClick,
        Modifier.fillMaxWidth().heightIn(min = Sizes.listRowMin),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.titleLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val style = MaterialTheme.typography.bodyMedium
                    val color = MaterialTheme.colorScheme.onSurfaceVariant
                    val progress = row.progress
                    Text(
                        if (progress.total == 0) {
                            stringResource(R.string.lists_no_items)
                        } else {
                            stringResource(R.string.lists_progress, progress.have, progress.total)
                        },
                        color = color,
                        style = style,
                    )
                    AfterSeparator(color, style) { SharingLabel(row.sharing, color, style) }
                    if (row.readOnly) {
                        AfterSeparator(color, style) {
                            Text(stringResource(R.string.lists_read_only), color = color, style = style)
                        }
                    }
                }
            }
            if (row.pinned) {
                Icon(
                    painterResource(R.drawable.ic_push_pin),
                    stringResource(R.string.lists_pinned),
                    // 16 dp to the chevron (wireframe 03): the Row's spacing and this, so other rows do not move
                    Modifier.padding(end = Spacing.s).size(Sizes.icon * SMALL_ICON_PERCENT / PERCENT),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), null)
        }
    }
}

/** The lock or group icon with Private, Shared or Shared by (LIST-01, wireframe 03). */
@Composable
private fun SharingLabel(
    sharing: Sharing,
    color: Color,
    style: TextStyle,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shared = sharing as? Sharing.Shared
        val by = shared?.by
        Icon(
            painterResource(if (shared == null) R.drawable.ic_lock else R.drawable.ic_group),
            null,
            Modifier.size(Sizes.icon * SMALL_ICON_PERCENT / PERCENT),
            tint = color,
        )
        Text(
            when {
                shared == null -> stringResource(R.string.lists_private)
                by == null -> stringResource(R.string.lists_shared)
                else -> stringResource(R.string.lists_shared_by, by)
            },
            color = color,
            style = style,
        )
    }
}

private const val SMALL_ICON_PERCENT = 75
private const val PERCENT = 100

@Composable
internal fun EmptyLists(
    modifier: Modifier = Modifier,
    under: Dp? = null,
) {
    CentredMessage(modifier, under = under) {
        Surface(
            Modifier.padding(bottom = Spacing.s).size(EmptyStateBubble),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_checklist), null, Modifier.size(EmptyStateIcon))
            }
        }
        Text(
            stringResource(R.string.lists_empty_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.lists_empty_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}

/** The lists could not be read (M2-152): not the empty state, as they may well be there. */
@Composable
internal fun UnreadLists(
    onRetry: () -> Unit,
    height: Int? = null,
    followed: Boolean = false,
    under: Dp? = null,
) {
    CentredMessage(height = height, followed = followed, under = under) {
        Text(
            stringResource(R.string.export_failed),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        OutlinedButton(onRetry, Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_retry)) }
    }
}

/**
 * The centred column of the screen's states without rows: it scrolls, clear of the Create list button. Inside a scroll,
 * [height] is the room it is centred in, in px. When an item [followed] it, the caller's [height] leaves the button's
 * room, so the message keeps none of its own. [under] is the room of the Offline bar over the bottom of the screen
 * (M2-412.2): the message is placed as if there were no bar, and can be scrolled clear of it.
 */
@Composable
internal fun CentredMessage(
    modifier: Modifier = Modifier,
    height: Int? = null,
    followed: Boolean = false,
    under: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val frame =
        if (height == null) {
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth().layout { measurable, constraints ->
                val placed = measurable.measure(constraints.copy(minHeight = height.coerceAtLeast(0)))
                layout(placed.width, placed.height) { placed.place(0, 0) }
            }
        }
    Column(
        modifier
            .then(frame)
            .centredAboveButton(
                Sizes.fab,
                Sizes.fab * 2 - Spacing.xl,
                followed,
                under,
            ).padding(horizontal = Spacing.xxl, vertical = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/**
 * Inside a vertical scroll, for the empty state (M2-130): centres the content in the viewport, higher up if needed to
 * leave [clearance] below it for the Create list button. It scrolls until [room] is free below it, and [bar] more where
 * the Offline bar lies over the bottom, so that content too tall for that can be scrolled out from under both.
 */
private fun Modifier.centredAboveButton(
    clearance: Dp,
    room: Dp,
    followed: Boolean,
    bar: Dp?,
): Modifier =
    layout { measurable, constraints ->
        val viewport = constraints.minHeight
        val content = measurable.measure(constraints.copy(minHeight = 0))
        val centred = ((viewport - content.height) / 2f).roundToInt()
        // [followed]: the button's room is the caller's to leave
        val clear = if (followed) 0 else clearance.roundToPx()
        val spare = (if (followed) 0 else room.roundToPx()) + (bar?.roundToPx() ?: 0)
        val top = minOf(centred, viewport - content.height - clear).coerceAtLeast(0)
        layout(content.width, maxOf(viewport, top + content.height + spare)) {
            content.place(0, top)
        }
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun HomeScreenPreview() {
    TallyTheme { HomeScreen(ListsActions({}, {}, {}, {}, {}), onOpenList = {}, onHousehold = {}, onOpenArchive = {}) }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun HomeScreenListsPreview() {
    val rows =
        listOf(
            ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna"), pinned = true),
            ListRow("b", "Indk\u00F8b", Progress(2, 11), Sharing.Shared(null)),
            ListRow("c", "Board games", Progress(0, 0), Sharing.Private),
        )
    TallyTheme {
        HomeScreen(
            state = ListsUiState.Loaded(rows),
            actions = ListsActions({}, {}, {}, {}, {}),
            onOpenList = {},
            onHousehold = {},
            onOpenArchive = {},
        )
    }
}
