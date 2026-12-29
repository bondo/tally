package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
    val lift: (String) -> Unit = {},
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

/** Where the finger has the held row's top, in the list's own pixels. */
internal class DragPosition(
    private val list: LazyListState,
) {
    var top by mutableFloatStateOf(0f)
        private set

    private fun shown(id: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    fun finger(
        id: String,
        drag: DragCallbacks,
        lifting: () -> Unit,
    ) = Finger(
        start = {
            lifting()
            shown(id)?.let {
                top = it.offset.toFloat()
                drag.lift(id)
            }
        },
        by = { top += it },
        end = drag.drop,
        cancel = drag.cancel,
    )

    /** How far from its place in the list the row of [id] is drawn. */
    fun offset(id: String): Float = shown(id)?.let { top - it.offset } ?: 0f
}

/**
 * The position of a drag over [list], which shows [rows] with the row of [held] under a finger. As the finger passes
 * half of another row, that row makes room.
 */
@Composable
internal fun rememberDragPosition(
    list: LazyListState,
    rows: List<ListItem>,
    held: String?,
    drag: DragCallbacks,
): DragPosition {
    val position = remember(list) { DragPosition(list) }
    val latest by rememberUpdatedState(rows)
    val callbacks by rememberUpdatedState(drag)
    // The finger is gone with the list (a rotation): nothing would ever drop the row
    DisposableEffect(list) { onDispose { callbacks.cancel() } }
    if (held != null) {
        LaunchedEffect(held) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo to position.top }.collect { (shown, top) ->
                val own = shown.firstOrNull { it.key == held } ?: return@collect
                // Only a layout of these very rows says which row is where
                if (latest.getOrNull(own.index)?.id != held) return@collect
                val bottom = top + own.size
                // Never to a place wholly out of view, past a tall row an edge cuts off: the row would no longer be
                // laid out, so it could not be drawn under the finger or moved back
                val info = list.layoutInfo
                val target =
                    shown.lastOrNull {
                        it.index > own.index && bottom > it.offset + it.size / 2 &&
                            it.offset + it.size - own.size < info.viewportEndOffset
                    }
                        ?: shown.firstOrNull {
                            it.index < own.index && top < it.offset + it.size / 2 &&
                                it.offset + own.size > info.viewportStartOffset
                        }
                        ?: return@collect
                // The list would else follow the first row as it moves, by its key
                list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                callbacks.to(target.index)
            }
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
