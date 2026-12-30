package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.domain.list.ListItem

/** What a drag of a row asks of the model ([lift], [dragTo], [drop], [cancelDrag]). */
data class DragCallbacks(
    val lift: (String) -> Boolean = { false },
    val to: (Int) -> Unit = {},
    val drop: () -> Unit = {},
    val cancel: () -> Unit = {},
)

/** What a handle does with the finger that drags it; [by] is in pixels downwards. */
internal class Finger(
    val start: () -> Unit,
    val by: (Float) -> Unit,
    val end: () -> Unit,
    val cancel: () -> Unit,
)

/** Starts a drag once the finger on the handle has moved; a tap stays a tap. */
@Composable
internal fun Modifier.dragged(finger: Finger): Modifier {
    val latest by rememberUpdatedState(finger)
    return pointerInput(Unit) {
        detectDragGestures(
            onDragStart = { latest.start() },
            onDragEnd = { latest.end() },
            onDragCancel = { latest.cancel() },
        ) { change, amount ->
            change.consume()
            latest.by(amount.y)
        }
    }
}

/** Where the finger has the held row's top, in the list's own pixels, and which row that moves it past. */
internal class DragPosition(
    private val list: LazyListState,
) {
    var top by mutableFloatStateOf(0f)
        private set

    /** The rows last composed. */
    var rows: List<ListItem> = emptyList()
        private set

    /** The id of the held row last composed. */
    private var held: String? = null

    /** Whether a new order was asked for that no composition has shown yet: a flick is over before there is one. */
    private var reordering = false

    /** The row whose handle the drag started on: a finger on another one does nothing meanwhile. */
    private var owner: String? = null

    /** The index last asked for. */
    private var asked = -1

    private fun shown(id: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    fun finger(
        id: String,
        drag: DragCallbacks,
        lifting: () -> Unit,
    ) = Finger(
        start = {
            val row = shown(id)
            if (owner == null && row != null) {
                lifting()
                top = row.offset.toFloat()
                // Refused while a dropped row is still on its way: this finger then drags nothing
                if (drag.lift(id)) {
                    owner = id
                    asked = row.index
                }
            }
        },
        by = {
            if (owner == id) {
                top += it
                makeRoom(id, drag)
            }
        },
        end = {
            if (owner == id) {
                owner = null
                drag.drop()
            }
        },
        cancel = {
            if (owner == id) {
                owner = null
                reordering = false
                drag.cancel()
            }
        },
    )

    /**
     * The drag is over also when no finger said so: the held row is gone. A defence: its handle then leaves too, which
     * cancels its finger.
     */
    fun release() {
        owner = null
    }

    /** Asks for the held row of [id] where it is now: as the finger passes half of another row, that row makes room. */
    fun makeRoom(
        id: String,
        drag: DragCallbacks,
    ) {
        val laid = list.layoutInfo.visibleItemsInfo
        val own = laid.firstOrNull { it.key == id } ?: return
        // Only a layout of these very rows says which row is where
        if (rows.getOrNull(own.index)?.id != id) return
        val bottom = top + own.size
        // Never to a place wholly out of view, past a tall row an edge cuts off: the row would no longer be laid out,
        // so it could not be drawn under the finger or moved back
        val info = list.layoutInfo
        val passed =
            laid.lastOrNull {
                it.index > own.index && bottom > it.offset + it.size / 2 &&
                    it.offset + it.size - own.size < info.viewportEndOffset
            }
                ?: laid.firstOrNull {
                    it.index < own.index && top < it.offset + it.size / 2 &&
                        it.offset + own.size > info.viewportStartOffset
                }
        // Back over its own place before the list was laid out again is a move too
        val target = (passed ?: own).index
        if (target != asked) {
            asked = target
            // Back over its own place before a composition showed another, nothing is left to show
            reordering = target != own.index
            drag.to(target)
        }
    }

    /** Takes the [shown] rows of a composition, with the row of [now] held. */
    fun composed(
        shown: List<ListItem>,
        now: String?,
    ) {
        val reordered = rows.map { it.id } != shown.map { it.id }
        // Else the list would follow the first row as it moves, by its key. A cancel puts the rows back as they were
        val dragged = now != null || held != null || reordering
        if (reordered && dragged) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        if (reordered) reordering = false
        rows = shown
        held = now
    }

    /** How far from its place in the list the row of [id] is drawn. */
    fun offset(id: String): Float = shown(id)?.let { top - it.offset } ?: 0f
}

/** The position of a drag over [list], which shows [rows] with the row of [held] under a finger. */
@Composable
internal fun rememberDragPosition(
    list: LazyListState,
    rows: List<ListItem>,
    held: String?,
    drag: DragCallbacks,
): DragPosition {
    val position = remember(list) { DragPosition(list) }
    val callbacks by rememberUpdatedState(drag)
    // The finger is gone with the list (a rotation): nothing would ever drop the row
    DisposableEffect(list) { onDispose { callbacks.cancel() } }
    // Before the list is laid out with these rows
    SideEffect { position.composed(rows, held) }
    LaunchedEffect(held) {
        if (held == null) {
            position.release()
        } else {
            // The list may move under a still finger
            snapshotFlow { list.layoutInfo.visibleItemsInfo to position.top }
                .collect { position.makeRoom(held, callbacks) }
        }
    }
    return position
}

/**
 * The row of [id] in [scope] while a row is [held]: that one is lifted under the finger (wireframe 79), the others
 * slide to make room.
 */
@Composable
internal fun Modifier.draggedRow(
    scope: LazyItemScope,
    id: String,
    held: String?,
    position: DragPosition,
): Modifier =
    when (held) {
        null -> {
            this
        }

        id -> {
            zIndex(1f)
                .graphicsLayer {
                    translationY = position.offset(id)
                    shadowElevation = Spacing.xs.toPx()
                }.background(MaterialTheme.colorScheme.surfaceContainerHigh)
        }

        else -> {
            with(scope) { animateItem(fadeInSpec = null, fadeOutSpec = null) }
        }
    }
