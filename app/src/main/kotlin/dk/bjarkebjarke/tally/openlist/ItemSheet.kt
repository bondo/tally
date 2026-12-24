package dk.bjarkebjarke.tally.openlist

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.contentWidth
import dk.bjarkebjarke.tally.sideInsets

private const val SLIDE_MILLIS = 300
private const val SCRIM_ALPHA = 0.32f
private const val FLING_DP_PER_SECOND = 500f
private const val DISMISS_FRACTION = 3

/**
 * The add and edit sheets' shared container (bug #958). A bottom sheet in its own window with `imePadding()` and a
 * plain slide animation: the keyboard's inset moves the sheet without resizing anything the slide depends on, so the
 * sheet and the keyboard rise together. Dismissed by Back, a tap on the scrim, a drag down on the handle or the
 * dismiss action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ItemSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val flingPx = LocalDensity.current.density * FLING_DP_PER_SECOND
    val closeLabel = stringResource(R.string.item_sheet_close)
    // A preview draws one frame, before the slide: there the sheet starts risen.
    val start = if (LocalInspectionMode.current) 1f else 0f
    val slide = remember { Animatable(start) }
    var drag by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { slide.animateTo(1f, tween(SLIDE_MILLIS)) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
            Box(
                Modifier
                    .fillMaxSize()
                    .alpha(slide.value)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                    .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)
                    .semantics {
                        contentDescription = closeLabel
                        traversalIndex = 1f // after the sheet
                    }.testTag(ItemSheetTags.SCRIM),
            )
            Surface(
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(sideInsets())
                    .contentWidth()
                    .imePadding()
                    .statusBarsPadding()
                    .onSizeChanged { height = it.height }
                    .graphicsLayer { translationY = (1f - slide.value) * size.height + drag }
                    .semantics { paneTitle = title },
                BottomSheetDefaults.ExpandedShape,
                BottomSheetDefaults.ContainerColor,
                tonalElevation = BottomSheetDefaults.Elevation,
            ) {
                Column {
                    SheetHandle(
                        onDrag = { drag = (drag + it).coerceAtLeast(0f) },
                        onDragEnd = { velocity ->
                            if (drag > height / DISMISS_FRACTION || velocity > flingPx) onDismiss() else drag = 0f
                        },
                        onDismiss = onDismiss,
                    )
                    content()
                }
            }
        }
    }
}

/** The drag handle: dragging it moves the sheet, and it carries the dismiss action for accessibility services. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetHandle(
    onDrag: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .testTag(ItemSheetTags.HANDLE)
            .draggable(
                rememberDraggableState(onDrag),
                Orientation.Vertical,
                onDragStopped = { onDragEnd(it) },
            ).semantics {
                dismiss {
                    onDismiss()
                    true
                }
            },
        Alignment.Center,
    ) { BottomSheetDefaults.DragHandle() }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ItemSheetPreview() {
    TallyTheme {
        ItemSheet("Add item", onDismiss = {}) { Text("Bell", Modifier.padding(Spacing.l)) }
    }
}
