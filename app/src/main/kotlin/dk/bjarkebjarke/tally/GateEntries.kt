package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.update.UpdateScreen

/**
 * The start-up gates' screens, each the only entry on the back stack. The household notice is not here: TallyApp shows
 * it over the home.
 */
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
