package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.update.UpdateScreen

/** The start-up gates' screens: each is the only entry on the back stack. */
internal fun EntryProviderScope<Any>.gateEntries(
    signIn: @Composable () -> Unit,
    verifyEmail: @Composable () -> Unit,
    enterName: @Composable () -> Unit,
) {
    entry<StartStep.Update> { UpdateScreen() }
    entry<StartStep.SignIn> { signIn() }
    entry<StartStep.VerifyEmail> { verifyEmail() }
    entry<StartStep.EnterName> { enterName() }
}
