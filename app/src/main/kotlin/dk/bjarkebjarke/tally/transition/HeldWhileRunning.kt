package dk.bjarkebjarke.tally.transition

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.navigation3.ui.LocalNavAnimatedContentScope

/**
 * Keeps what a screen shows still while a transition runs (M2-92, #956): the value shown when it started (else
 * the first one seen while it runs) is shown until it stops, then the latest one, once. A screen is composed
 * once before the transition's `running` turns true, so that value is the one it was last shown with. Events in
 * ([view]), state out; no clock and no Compose inside, so it is unit tested alone. A value for which [holdable]
 * is false (a list that is gone) is shown at once and holds nothing.
 */
class HeldWhileRunning<T : Any>(
    private val holdable: (T) -> Boolean = { true },
) {
    private var held: T? = null
    private var shown: T? = null

    /** What to show for [latest] while the transition [running] or not. */
    fun view(
        latest: T,
        running: Boolean,
    ): T {
        if (!running || !holdable(latest)) {
            held = null
            shown = latest.takeIf { holdable(it) }
            return latest
        }
        return held ?: (shown ?: latest).also { held = it }
    }
}

/** [HeldWhileRunning] for a composition: [latest] as it is shown while [running]. */
@Composable
fun <T : Any> heldWhileRunning(
    latest: T,
    running: Boolean,
    holdable: (T) -> Boolean = { true },
): T = remember { HeldWhileRunning(holdable) }.view(latest, running)

/**
 * Whether the screen's navigation transition is under way: running, or about to (its target differs from its current
 * state in the frame that starts it, before it reports running).
 */
@Composable
@ReadOnlyComposable
fun isTransitioning(): Boolean {
    val transition = LocalNavAnimatedContentScope.current.transition
    return transition.isRunning || transition.currentState != transition.targetState
}
