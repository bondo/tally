package dk.bjarkebjarke.tally.transition

import androidx.compose.animation.EnterExitState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.navigation3.ui.LocalNavAnimatedContentScope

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

/** Whether the screen is on its way out, or under another one: not while it is opened again before it was gone. */
@Composable
@ReadOnlyComposable
fun isLeaving(): Boolean = LocalNavAnimatedContentScope.current.transition.targetState == EnterExitState.PostExit
