package dk.bjarkebjarke.tally.secondfactor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * The code step over a host's screen (AUTH-04.4, AUTH-09.3): while [needed] is set the host says so ([onShow] spends
 * the flag, once) and [codeStepScreen] (a [SecondFactorRoute]) shows instead of [content]. Back returns to [content];
 * an accepted code calls [onDone] and nothing waiting for a code any more calls [onExpire], each then back on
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
    var codeStep by rememberSaveable { mutableStateOf(false) }
    SideEffect(needed) {
        if (needed) {
            codeStep = true
            onShow()
        }
    }
    if (codeStep) {
        codeStepScreen(
            { codeStep = false },
            {
                codeStep = false
                onDone()
            },
            {
                codeStep = false
                onExpire()
            },
        )
    } else {
        content()
    }
}

/** What hosts the code step around [content]: the first argument is the host's "a code is needed" flag. */
typealias SecondFactorSlot = @Composable (needed: Boolean, content: @Composable () -> Unit) -> Unit

/** The code screen as a host shows it: [SecondFactorRoute] with its back, done and start-again callbacks. */
typealias SecondFactorStep =
    @Composable (onBack: () -> Unit, onDone: () -> Unit, onStartAgain: () -> Unit) -> Unit
