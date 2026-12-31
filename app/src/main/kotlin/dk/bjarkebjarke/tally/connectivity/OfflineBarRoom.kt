package dk.bjarkebjarke.tally.connectivity

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import kotlin.math.max
import kotlin.math.roundToInt

private enum class Slot { Bars, Content }

/**
 * Gives [content] the room the bar takes over the bottom of a screen (M2-412.1, choice A of M2-O11): the height of the
 * taller of its two texts at the width and text size here, also while neither is shown, so that nothing moves when the
 * bar comes and goes.
 */
@Composable
internal fun WithOfflineBarRoom(
    modifier: Modifier = Modifier,
    content: @Composable (Dp) -> Unit,
) {
    SubcomposeLayout(modifier) { constraints ->
        // Measured, never placed
        val room =
            subcompose(Slot.Bars) {
                listOf(BannerState.Offline, BannerState.Waiting).forEach {
                    Box(Modifier.clearAndSetSemantics {}) { OfflineBanner(it) }
                }
            }.maxOf { it.measure(Constraints(maxWidth = constraints.maxWidth)).height }
        val screen = subcompose(Slot.Content) { content(room.toDp()) }.map { it.measure(constraints) }
        layout(screen.maxOf { it.width }, screen.maxOf { it.height }) { screen.forEach { it.place(0, 0) } }
    }
}

/**
 * Places the content, inside a vertical scroll, in the middle of the height it is given, as if no bar lay over the
 * bottom. Where the content then reaches under a bar of height [room], there is that much more to scroll, so that it
 * can be moved clear. [under] is the empty room the content has under itself already.
 */
internal fun Modifier.centredClearOfBar(
    room: Dp,
    under: Dp,
): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minHeight = 0))
        val height = max(constraints.minHeight, placeable.height)
        val top = ((height - placeable.height) / 2f).roundToInt()
        val reach = top + placeable.height + room.roundToPx() - under.roundToPx()
        layout(placeable.width, max(height, reach)) { placeable.place(0, top) }
    }

/** A row that is focused, or else asked into view, in [content] is scrolled clear of the [covered] bottom. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ClearOfBar(
    covered: Dp,
    content: @Composable () -> Unit,
) {
    val usual = LocalBringIntoViewSpec.current
    val pixels = with(LocalDensity.current) { covered.toPx() }
    val spec =
        remember(usual, pixels) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(
                    offset: Float,
                    size: Float,
                    containerSize: Float,
                ): Float = usual.calculateScrollDistance(offset, size, containerSize - pixels)
            }
        }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/** The height the bar takes at the bottom of the screen, whether or not it is [shown]. */
internal data class BarRoom(
    val room: Dp,
    val shown: Boolean,
) {
    /** How much of the bottom of the list the bar lies over now. */
    val covered: Dp get() = if (shown) room else 0.dp
}

/** The offline or waiting bar (SYNC-01) above the system's bar; TalkBack reads it last. */
@Composable
internal fun BottomBar(banner: BannerState) {
    if (banner == BannerState.None) return
    Box(
        Modifier
            .windowInsetsPadding(ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Bottom))
            .semantics {
                isTraversalGroup = true
                traversalIndex = 1f
            },
    ) {
        OfflineBanner(banner)
    }
}

/** The Scaffold's [padding] without the bar's height: at the bottom the system's inset alone. */
@Composable
internal fun Modifier.underBar(padding: PaddingValues): Modifier {
    val direction = LocalLayoutDirection.current
    return padding(
        start = padding.calculateStartPadding(direction),
        top = padding.calculateTopPadding(),
        end = padding.calculateEndPadding(direction),
        bottom = ScaffoldDefaults.contentWindowInsets.asPaddingValues().calculateBottomPadding(),
    )
}
