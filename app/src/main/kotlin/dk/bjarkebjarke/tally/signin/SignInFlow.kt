package dk.bjarkebjarke.tally.signin

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * The sign-in step of the start gates (AUTH-01, AUTH-07): the sign-in screen, and over it the email sign-in screen
 * ("Use email and password"). Back from the email screen returns to the sign-in screen. The screens that sign-in
 * leads to (create account M1-136, reset M1-135) are added here by their tasks. The screens are slots, so the flow
 * holds no view model.
 */
@Composable
fun SignInFlow(
    signIn: @Composable (onEmail: () -> Unit) -> Unit,
    emailSignIn: @Composable (onBack: () -> Unit) -> Unit,
) {
    var emailOpen by rememberSaveable { mutableStateOf(false) }
    if (emailOpen) {
        BackHandler { emailOpen = false }
        emailSignIn { emailOpen = false }
    } else {
        signIn { emailOpen = true }
    }
}
