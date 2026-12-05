package dk.bjarkebjarke.tally

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.home.HomeScreen
import dk.bjarkebjarke.tally.household.HouseholdNoticeDialog
import dk.bjarkebjarke.tally.signin.NoVerifyEmailActions
import dk.bjarkebjarke.tally.signin.SignInScreen
import dk.bjarkebjarke.tally.signin.SignInUiState
import dk.bjarkebjarke.tally.signin.VerifyEmailScreen
import dk.bjarkebjarke.tally.signin.VerifyEmailUiState
import dk.bjarkebjarke.tally.start.NameStepActions
import dk.bjarkebjarke.tally.start.NameStepScreen
import dk.bjarkebjarke.tally.start.NameStepUiState
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.start.StartViewModel
import dk.bjarkebjarke.tally.update.UpdateScreen

/** The app root: collects the start-up state of [viewModel] (checklist sections 1 and 2: state hoisted to the root). */
@Composable
fun TallyApp(
    viewModel: StartViewModel,
    modifier: Modifier = Modifier,
    signIn: @Composable () -> Unit = { SignInScreen(SignInUiState(), {}, {}, {}) },
    verifyEmail: @Composable () -> Unit = { VerifyEmailScreen(VerifyEmailUiState(), NoVerifyEmailActions) },
    enterName: @Composable () -> Unit = { NameStepScreen(NameStepUiState(), NameStepActions({}, {})) },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    onInviteClose: () -> Unit = {},
    account: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    avatarInitial: () -> String = { "" },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TallyApp(
        state,
        modifier,
        signIn = signIn,
        verifyEmail = verifyEmail,
        enterName = enterName,
        household = household,
        pendingInvite = pendingInvite,
        join = join,
        onInviteClose = onInviteClose,
        account = account,
        avatarInitial = avatarInitial,
        onAcknowledgeNotice = viewModel::acknowledgeNotice,
    )
}

/**
 * The stateless root: one Navigation 3 [NavDisplay] whose back stack is the step the start-up gates chose (P10). A
 * changed step replaces the stack, so Back never returns to a passed gate; with one entry, system Back leaves the app.
 * The home pushes the household screen ([household], M1-19.3) or Account ([account], M1-123, opened by the avatar
 * that shows [avatarInitial]; without [account] there is no avatar), and their Back pops to the home. Behind a
 * household notice the home shows the avatar too, inert like its household icon, so the top bar does not change on OK.
 * A [pendingInvite] (the code of an opened invite link, M1-20) puts the join screen ([join]) over the home, and only
 * over the home: the sign-in, verification and name gates come first and the code waits; closing it is [onInviteClose].
 * The name step ([enterName], M1-39.2) has no back arrow: system Back on it leaves the app.
 */
@Composable
fun TallyApp(
    state: StartUiState,
    modifier: Modifier = Modifier,
    darkTheme: Boolean = isSystemInDarkTheme(),
    signIn: @Composable () -> Unit = { SignInScreen(SignInUiState(), {}, {}, {}) },
    verifyEmail: @Composable () -> Unit = { VerifyEmailScreen(VerifyEmailUiState(), NoVerifyEmailActions) },
    enterName: @Composable () -> Unit = { NameStepScreen(NameStepUiState(), NameStepActions({}, {})) },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    onInviteClose: () -> Unit = {},
    account: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    avatarInitial: () -> String = { "" },
    onAcknowledgeNotice: () -> Unit = {},
) {
    TallyTheme(darkTheme) {
        Surface(modifier.fillMaxSize()) {
            if (state is StartUiState.Ready) {
                // Saved across a recreated activity (R1-05), reset by a new step; closing it twice is harmless (R1-04).
                var householdOpen by rememberSaveable(state.route) { mutableStateOf(false) }
                var accountOpen by rememberSaveable(state.route) { mutableStateOf(false) }
                val onHome = state.route is StartStep.Home
                val invite = pendingInvite?.takeIf { onHome }
                val backStack: List<Any> =
                    buildList {
                        add(state.route)
                        when {
                            onHome && householdOpen -> add(HouseholdKey)
                            onHome && accountOpen && account != null -> add(AccountKey)
                        }
                        if (invite != null) add(JoinKey(invite))
                    }
                NavDisplay(
                    backStack = backStack,
                    onBack = {
                        if (invite != null) {
                            onInviteClose()
                        } else {
                            householdOpen = false
                            accountOpen = false
                        }
                    },
                    entryProvider =
                        entryProvider {
                            entry<StartStep.Update> { UpdateScreen() }
                            entry<StartStep.SignIn> { signIn() }
                            entry<StartStep.VerifyEmail> { verifyEmail() }
                            entry<StartStep.EnterName> { enterName() }
                            entry<StartStep.Notice> { key ->
                                HomeScreen(
                                    onHousehold = {},
                                    avatarInitial = avatarInitial(),
                                    onAccount = account?.let { {} },
                                )
                                HouseholdNoticeDialog(key.notice, onAcknowledgeNotice)
                            }
                            entry<StartStep.Home> {
                                HomeScreen(
                                    onHousehold = { householdOpen = true },
                                    avatarInitial = avatarInitial(),
                                    onAccount = account?.let { { accountOpen = true } },
                                )
                            }
                            entry<HouseholdKey> { household { householdOpen = false } }
                            entry<JoinKey> { key -> join(key.code, onInviteClose) }
                            entry<AccountKey> { account?.invoke { accountOpen = false } }
                        },
                )
            }
        }
    }
}

/** The household screen's place on the back stack above the home (M1-19.3). */
private data object HouseholdKey

/** The join screen's place on the back stack above the home (M1-20): one entry per invite code. */
private data class JoinKey(
    val code: String,
)

/** The Account screen's place on the back stack above the home (M1-123). */
private data object AccountKey

@Preview(locale = "da")
@PreviewLightDark
@Composable
private fun SignInPreview() {
    TallyApp(StartUiState.Ready(StartStep.SignIn))
}
