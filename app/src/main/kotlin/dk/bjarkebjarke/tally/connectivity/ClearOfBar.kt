package dk.bjarkebjarke.tally.connectivity

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlin.math.max

/**
 * For a [list] that the Offline bar lies over the lowest [covered] of: what gets the focus, or asks through a
 * `BringIntoViewRequester`, ends up above the bar (M2-412.5). Every scroller inside [list] gets the same, also a
 * popup's, which at most scrolls a little early.
 */
@Composable
internal fun BringingClearOfBar(
    covered: Dp,
    list: @Composable () -> Unit,
) {
    val plain = LocalBringIntoViewSpec.current
    val under = with(LocalDensity.current) { covered.toPx() }
    val spec =
        remember(plain, under) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(
                    offset: Float,
                    size: Float,
                    containerSize: Float,
                ) = plain.calculateScrollDistance(offset, size, max(0f, containerSize - under))
            }
        }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = list)
}
