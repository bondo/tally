package dk.bjarkebjarke.tally.signin

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * The sign-in step of the start gates (AUTH-01, AUTH-05, AUTH-07): the sign-in screen, over it the email sign-in screen
 * ("Use email and password"), and over that create account. Back returns one screen. The reset screen (M1-135) is
 * added here by its task. The screens are slots, so the flow holds no view model.
 */
@Composable
fun SignInFlow(
    signIn: @Composable (onEmail: () -> Unit) -> Unit,
    emailSignIn: @Composable (onBack: () -> Unit, onCreateAccount: () -> Unit) -> Unit,
    createAccount: @Composable (onBack: () -> Unit) -> Unit,
) {
    // 0: sign-in, 1: email sign-in, 2: create account. One back handler, so there is no handler swap on the way.
    var stage by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = stage > 0) { stage-- }
    when (stage) {
        0 -> signIn { stage = 1 }
        1 -> emailSignIn({ stage = 0 }, { stage = 2 })
        else -> createAccount { stage = 1 }
    }
}
