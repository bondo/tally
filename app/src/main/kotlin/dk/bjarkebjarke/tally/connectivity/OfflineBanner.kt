package dk.bjarkebjarke.tally.connectivity

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import kotlin.math.max
import kotlin.math.roundToInt

const val OFFLINE_BANNER_TAG = "offline_banner"

/**
 * SYNC-01 (OQ-14; wireframe 06): the bar that says the phone is offline and that changes are sent when it is online
 * again. It also has the words for changes that wait, which the app shows as [WaitingSign] instead (M2-412.3). The
 * text only, no count of waiting changes (M2 plan L14). A live region, so TalkBack says it when it appears.
 */
@Composable
fun OfflineBanner(
    state: BannerState,
    modifier: Modifier = Modifier,
) {
    OfflineBar(stringResource(state.text()), modifier)
}

/** The bar itself: the log of changes says with it that changes may be missing (LIST-08.9). */
@Composable
internal fun OfflineBar(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier.fillMaxWidth().testTag(OFFLINE_BANNER_TAG).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_cloud_off), null)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun BannerState.text(): Int =
    when (this) {
        BannerState.Waiting -> R.string.offline_banner_waiting
        else -> R.string.offline_banner
    }

private enum class Slot { Bars, Content }

/**
 * Gives [content] the room the bar takes over the bottom of a screen (M2-412.1, choice A of M2-O11): the height of the
 * tallest of [texts], those it can show on this screen, at the width and text size here, also while none is shown, so
 * that nothing moves when the bar comes and goes.
 */
@Composable
internal fun WithOfflineBarRoom(
    modifier: Modifier = Modifier,
    texts: List<String> = listOf(stringResource(R.string.offline_banner)),
    content: @Composable (Dp) -> Unit,
) {
    SubcomposeLayout(modifier) { constraints ->
        // Measured, never placed
        val room =
            subcompose(Slot.Bars) {
                texts.forEach {
                    Box(Modifier.clearAndSetSemantics {}) { OfflineBar(it) }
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
private fun Modifier.centredClearOfBar(
    room: Dp,
    under: Dp?,
): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minHeight = 0))
        val height = max(constraints.minHeight, placeable.height)
        val top = ((height - placeable.height) / 2f).roundToInt()
        val reach = top + placeable.height + room.roundToPx() - (under?.roundToPx() ?: 0)
        layout(placeable.width, max(height, reach)) { placeable.place(0, top) }
    }

/**
 * The offline bar (SYNC-01) inside the system's bars; TalkBack reads it last, as it is lowest. Changes that wait while
 * online have no bar but [WaitingSign] (M2-412.3).
 */
@Composable
internal fun BottomBar(banner: BannerState) {
    BottomBar(if (banner == BannerState.Offline) stringResource(R.string.offline_banner) else null)
}

/** The same bar with a screen's own words; none without a [text]. */
@Composable
internal fun BottomBar(text: String?) {
    if (text == null) return
    val insets =
        ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    Box(Modifier.windowInsetsPadding(insets)) {
        OfflineBar(text)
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

/** Scrolls as [centredClearOfBar] places; without a [room] the content stays as it is. */
@Composable
internal fun Modifier.scrollingClearOfBar(
    room: Dp?,
    under: Dp? = null,
): Modifier = if (room == null) this else verticalScroll(rememberScrollState()).centredClearOfBar(room, under)

/**
 * For a [list] that the Offline bar lies over the lowest [covered] of: what gets the focus, or asks through a
 * `BringIntoViewRequester`, ends up above the bar (M2-412.5). Every scroller inside [list] gets the same, also a
 * popup's, which at most scrolls a little early.
 */
@Composable
internal fun BringingClearOfBar(
    covered: Dp?,
    list: @Composable () -> Unit,
) {
    val plain = LocalBringIntoViewSpec.current
    val under = with(LocalDensity.current) { covered?.toPx() ?: 0f }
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

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun OfflineBannerPreview() {
    TallyTheme {
        OfflineBanner(BannerState.Offline)
    }
}
