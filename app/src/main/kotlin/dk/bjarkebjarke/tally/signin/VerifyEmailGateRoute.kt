package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The start gate's "check your email" screen (a signed-in account that is not verified, P10), as [content]. The
 * create-account view model's flag for the sign-in flow's screen (R3-01) is spent here.
 */
@Composable
fun VerifyEmailGateRoute(
    createAccount: CreateAccountViewModel,
    content: @Composable (onSignedOut: () -> Unit) -> Unit,
) {
    // A new account is signed in before create account answers, so the flag can be set after this shows: spend it
    // whenever it is set (R1-09), and again when Sign out leaves the screen.
    val created by createAccount.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(created.checkYourEmail) { if (created.checkYourEmail) createAccount.checkYourEmailShown() }
    content(createAccount::checkYourEmailShown)
}
