package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/**
 * The start gate's "check your email" screen (a signed-in account that is not verified, P10), as [content]. The
 * create-account view model's flag for the sign-in flow's screen (R3-01) is spent here.
 */
@Composable
fun VerifyEmailGateRoute(
    createAccount: CreateAccountViewModel,
    content: @Composable (onSignedOut: () -> Unit) -> Unit,
) {
    LaunchedEffect(Unit) { createAccount.checkYourEmailShown() }
    content {}
}
