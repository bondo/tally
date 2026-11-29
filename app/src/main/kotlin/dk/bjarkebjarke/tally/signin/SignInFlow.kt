package dk.bjarkebjarke.tally.signin

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * The sign-in step of the start gates (AUTH-01, AUTH-07, AUTH-08): the sign-in screen, over it the email sign-in screen
 * ("Use email and password"), and over that the reset password screen ("Forgot password?"). Back returns one screen.
 * The screen that sign-in leads to (create account, M1-136) is added here by its task. The screens are slots, so the
 * flow holds no view model.
 */
@Composable
fun SignInFlow(
    signIn: @Composable (onEmail: () -> Unit) -> Unit,
    emailSignIn: @Composable (onBack: () -> Unit, onForgotPassword: () -> Unit) -> Unit,
    resetPassword: @Composable (onBack: () -> Unit) -> Unit,
) {
    var emailOpen by rememberSaveable { mutableStateOf(false) }
    var resetOpen by rememberSaveable { mutableStateOf(false) }
    // One handler for both inner screens: Back closes the topmost one.
    BackHandler(enabled = emailOpen) { if (resetOpen) resetOpen = false else emailOpen = false }
    when {
        emailOpen && resetOpen -> resetPassword { resetOpen = false }
        emailOpen -> emailSignIn({ emailOpen = false }) { resetOpen = true }
        else -> signIn { emailOpen = true }
    }
}
