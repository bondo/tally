package dk.bjarkebjarke.tally.signin

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * The sign-in step of the start gates (AUTH-01, AUTH-05, AUTH-07, AUTH-08): the sign-in screen, over it the email
 * sign-in screen ("Use email and password"), and over that create account or reset password ("Forgot password?").
 * Back returns one screen. While [checkYourEmail] is set (AUTH-05, AUTH-10, R3-01), [verifyEmail] shows over all of
 * them. After a password or a Google account that was right for an account with two-step verification,
 * [secondFactor] (AUTH-09.3) shows over the screen that asked until its back or the sign-in ends. The screens are
 * slots, so the flow holds no view model.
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
    checkYourEmail: Boolean = false,
    verifyEmail: @Composable () -> Unit = {},
    secondFactorNeeded: Boolean = false,
    spendSecondFactor: () -> Unit = {},
    secondFactor: @Composable (onBack: () -> Unit) -> Unit = {},
) {
    // 0: sign-in, 1: email sign-in, 2: create account, 3: reset password. One back handler: no handler swap.
    var stage by rememberSaveable { mutableIntStateOf(0) }
    // M2-49.5.4, M2-134 (AUTH-09.3): the code step over the screen that asked, once it says a code is needed.
    var codeStep by rememberSaveable { mutableStateOf(false) }
    SideEffect(secondFactorNeeded) {
        if (secondFactorNeeded) {
            codeStep = true
            spendSecondFactor()
        }
    }
    BackHandler(enabled = stage > 0 || codeStep) {
        if (codeStep) codeStep = false else stage = if (stage == RESET) EMAIL else stage - 1
    }
    // R3-01: an email that has an account signs nobody in, so the screen is only this flag, in memory (a cold start
    // opens sign-in). The stage goes back to sign-in when the flag is set, so that Sign out from the screen lands on
    // the same screen whether or not the email had an account (AUTH-10), and Back is not the flow's meanwhile.
    SideEffect(checkYourEmail) { if (checkYourEmail) stage = 0 }
    if (checkYourEmail) {
        verifyEmail()
        return
    }
    if (codeStep) {
        secondFactor { codeStep = false }
        return
    }
    when (stage) {
        0 -> signIn { stage = 1 }
        EMAIL -> emailSignIn({ stage = 0 }, { stage = 2 }, { stage = RESET })
        2 -> createAccount { stage = EMAIL }
        else -> resetPassword { stage = EMAIL }
    }
}

private const val EMAIL = 1
private const val RESET = 3
