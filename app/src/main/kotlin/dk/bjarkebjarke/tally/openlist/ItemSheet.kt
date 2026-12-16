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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

private const val SLIDE_MILLIS = 300
private const val SCRIM_ALPHA = 0.32f
private const val FLING_PX_PER_SECOND = 1_500f
private const val DISMISS_FRACTION = 3

/**
 * The add and edit sheets' shared container (bug #958). A bottom sheet in its own window with `imePadding()` and a
 * plain slide animation: the keyboard's inset moves the sheet without resizing anything the slide depends on, so the
 * sheet and the keyboard rise together. Dismissed by Back, a tap on the scrim, a drag down or the dismiss action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ItemSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { slide.animateTo(1f, tween(SLIDE_MILLIS)) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .alpha(slide.value)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                    .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)
                    .testTag(ItemSheetTags.SCRIM),
            )
            Surface(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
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
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .testTag(ItemSheetTags.HANDLE)
                            .draggable(
                                rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
                                Orientation.Vertical,
                                onDragStopped = { velocity ->
                                    if (drag > height / DISMISS_FRACTION || velocity > FLING_PX_PER_SECOND) {
                                        onDismiss()
                                    } else {
                                        scope.launch { drag = 0f }
                                    }
                                },
                            ).semantics {
                                dismiss {
                                    onDismiss()
                                    true
                                }
                            },
                        Alignment.Center,
                    ) { BottomSheetDefaults.DragHandle() }
                    content()
                }
            }
        }
    }
}
