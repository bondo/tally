package dk.bjarkebjarke.tally.signin

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay

/**
 * The sign-in step of the start gates (AUTH-01, AUTH-05, AUTH-07, AUTH-08), as one Navigation 3 [NavDisplay]: the
 * sign-in screen, over it the email sign-in screen ("Use email and password"), and over that create account or reset
 * password ("Forgot password?"). Back returns one screen; the back stack is saved. While [checkYourEmail] is set
 * (AUTH-05, AUTH-10, R3-01), [verifyEmail] is the only entry, so it covers all of them. After a password or a Google
 * account that was right for an account with two-step verification, [secondFactor] (AUTH-09.3) is pushed over the
 * screen that asked, until its back or the sign-in ends. When nothing waits for the code any more, [secondFactorEnded]
 * is told whether the email screen is open, and the flow returns to it, else to sign-in. [carryEmail] is called as
 * reset password opens (true) and is left with Back (false), so the typed email goes along. The screens are slots,
 * so the flow holds no view model.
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
    secondFactorEnded: (askedByEmail: Boolean) -> Unit = {},
    secondFactor: @Composable (onBack: () -> Unit, onStartAgain: () -> Unit) -> Unit = { _, _ -> },
    carryEmail: (toReset: Boolean) -> Unit = {},
) {
    val backStack = rememberSaveable(saver = SignInBackStackSaver) { mutableStateListOf(SignInKey.SignIn) }
    // Screens opened over the email screen, whose entry keeps its saved state: a new number is an opening (OnOpened).
    val covered = rememberSaveable { mutableIntStateOf(0) }
    SideEffect(backStack.size) { if (backStack.size > 2) covered.intValue++ }
    // M2-49.5.4, M2-134 (AUTH-09.3): the code step over the screen that asked, once it says a code is needed.
    SideEffect(secondFactorNeeded) {
        if (secondFactorNeeded) {
            if (SignInKey.SecondFactor !in backStack) backStack.add(SignInKey.SecondFactor)
            spendSecondFactor()
        }
    }
    // R3-01: an email that has an account signs nobody in with another password, so the screen is only this flag,
    // in memory (a cold start opens sign-in), and its key is never on the saved stack. That stack goes back to
    // sign-in when the flag is set, so that Sign out from the screen lands on the same screen whether or not the
    // email had an account (AUTH-10).
    SideEffect(checkYourEmail) { if (checkYourEmail) backStack.removeRange(1, backStack.size) }

    NavDisplay(
        // One entry, so Back is not the flow's while the check-your-email screen shows.
        backStack = if (checkYourEmail) listOf(SignInKey.CheckYourEmail) else backStack,
        onBack = {
            val top = backStack.last()
            if (top == SignInKey.ResetPassword) carryEmail(false)
            backStack.close(top)
        },
        // The screens swap at once: one that animated away would keep its buttons and its own back handler meanwhile.
        transitionSpec = { swapAtOnce },
        popTransitionSpec = { swapAtOnce },
        predictivePopTransitionSpec = { swapAtOnce },
        entryProvider =
            entryProvider {
                entry<SignInKey> { key ->
                    when (key) {
                        SignInKey.SignIn -> {
                            signIn { backStack.open(key, SignInKey.Email) }
                        }

                        SignInKey.Email -> {
                            key(remember { covered.intValue }) {
                                emailSignIn(
                                    { backStack.close(key) },
                                    { backStack.open(key, SignInKey.CreateAccount) },
                                    {
                                        carryEmail(true)
                                        backStack.open(key, SignInKey.ResetPassword)
                                    },
                                )
                            }
                        }

                        SignInKey.CreateAccount -> {
                            createAccount { backStack.close(key) }
                        }

                        SignInKey.ResetPassword -> {
                            resetPassword {
                                carryEmail(false)
                                backStack.close(key)
                            }
                        }

                        SignInKey.SecondFactor -> {
                            secondFactor({ backStack.close(key) }) { backStack.endCodeStep(secondFactorEnded) }
                        }

                        SignInKey.CheckYourEmail -> {
                            verifyEmail()
                        }
                    }
                }
            },
    )
}

/** The sign-in step's screens, as the keys of its back stack. [CheckYourEmail] is never saved (R3-01). */
private enum class SignInKey { SignIn, Email, CreateAccount, ResetPassword, SecondFactor, CheckYourEmail }

// Each call acts only for the screen on top, so a second tap on a screen that is going away does nothing.
private fun MutableList<SignInKey>.open(
    from: SignInKey,
    to: SignInKey,
) {
    if (last() == from) add(to)
}

// The first screen stays: two Backs before the next frame would else empty the stack.
private fun MutableList<SignInKey>.close(screen: SignInKey) {
    if (size > 1 && last() == screen) removeAt(lastIndex)
}

private val swapAtOnce = EnterTransition.None togetherWith ExitTransition.None

private val SignInBackStackSaver =
    listSaver<SnapshotStateList<SignInKey>, SignInKey>(
        save = { it.toList() },
        restore = { it.toMutableStateList() },
    )

/**
 * Leaves a code step that nothing waits for, once. The email screen may be under more than the code step: its links
 * stay usable while the sign-in runs.
 */
private fun SnapshotStateList<SignInKey>.endCodeStep(ended: (askedByEmail: Boolean) -> Unit) {
    if (last() != SignInKey.SecondFactor) return
    val byEmail = SignInKey.Email in this
    ended(byEmail)
    val asked = if (byEmail) SignInKey.Email else SignInKey.SignIn
    while (last() != asked) removeAt(lastIndex)
}
