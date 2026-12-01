package dk.bjarkebjarke.tally.signin

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * The sign-in step of the start gates (AUTH-01, AUTH-05, AUTH-07, AUTH-08): the sign-in screen, over it the email
 * sign-in screen ("Use email and password"), and over that create account or reset password ("Forgot password?").
 * Back returns one screen. The screens are slots, so the flow holds no view model.
 */
@Composable
fun SignInFlow(
    signIn: @Composable (onEmail: () -> Unit) -> Unit,
    emailSignIn: @Composable (
        onBack: () -> Unit,
        onCreateAccount: () -> Unit,
        onForgotPassword: () -> Unit,
    ) -> Unit,
    createAccount: @Composable (onBack: () -> Unit) -> Unit,
    resetPassword: @Composable (onBack: () -> Unit) -> Unit,
) {
    // 0: sign-in, 1: email sign-in, 2: create account, 3: reset password. One back handler: no handler swap.
    var stage by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = stage > 0) { stage = if (stage == RESET) EMAIL else stage - 1 }
    when (stage) {
        0 -> signIn { stage = 1 }
        EMAIL -> emailSignIn({ stage = 0 }, { stage = 2 }, { stage = RESET })
        2 -> createAccount { stage = EMAIL }
        else -> resetPassword { stage = EMAIL }
    }
}

private const val EMAIL = 1
private const val RESET = 3
