package dk.bjarkebjarke.tally.secondfactor

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay

/**
 * The code step over a host's screen (AUTH-04.4, AUTH-09.3), as one Navigation 3 [NavDisplay]: [content], and over it
 * the code screen while [needed] has asked for it ([onShow] spends the flag, once). The back stack is saved, and the
 * content's saved state is kept under the code step. [codeStepScreen] (a [SecondFactorRoute]) returns one screen on
 * Back; an accepted code calls [onDone] and nothing waiting for a code any more calls [onExpire], each then back on
 * [content].
 */
@Composable
fun SecondFactorHost(
    needed: Boolean,
    onShow: () -> Unit,
    onDone: () -> Unit,
    onExpire: () -> Unit,
    codeStepScreen: SecondFactorStep,
    content: @Composable () -> Unit,
) {
    val backStack = rememberSaveable(saver = HostBackStackSaver) { mutableStateListOf(HostKey.Content) }
    SideEffect(needed) {
        if (needed) {
            if (HostKey.CodeStep !in backStack) backStack.add(HostKey.CodeStep)
            onShow()
        }
    }
    NavDisplay(
        backStack = backStack,
        onBack = { backStack.closeCodeStep() },
        // The screens swap at once: one that animated away would keep its buttons and its own back handler meanwhile.
        transitionSpec = { swapAtOnce },
        popTransitionSpec = { swapAtOnce },
        predictivePopTransitionSpec = { swapAtOnce },
        entryProvider =
            entryProvider {
                entry<HostKey> { key ->
                    when (key) {
                        HostKey.Content -> {
                            content()
                        }

                        HostKey.CodeStep -> {
                            codeStepScreen(
                                { backStack.closeCodeStep() },
                                { if (backStack.closeCodeStep()) onDone() },
                                { if (backStack.closeCodeStep()) onExpire() },
                            )
                        }
                    }
                }
            },
    )
}

/** The host's two screens, as the keys of its back stack. */
private enum class HostKey { Content, CodeStep }

// True for the call that removes the code step. A popped screen stays composed for a frame and may still take an
// answer: nobody asked for it any more, so it calls nothing.
private fun MutableList<HostKey>.closeCodeStep(): Boolean = remove(HostKey.CodeStep)

private val swapAtOnce = EnterTransition.None togetherWith ExitTransition.None

private val HostBackStackSaver =
    listSaver<SnapshotStateList<HostKey>, HostKey>(
        save = { it.toList() },
        restore = { it.toMutableStateList() },
    )

/** What hosts the code step around [content]: the first argument is the host's "a code is needed" flag. */
typealias SecondFactorSlot = @Composable (needed: Boolean, content: @Composable () -> Unit) -> Unit

/** The code screen as a host shows it: [SecondFactorRoute] with its back, done and start-again callbacks. */
typealias SecondFactorStep =
    @Composable (onBack: () -> Unit, onDone: () -> Unit, onStartAgain: () -> Unit) -> Unit
