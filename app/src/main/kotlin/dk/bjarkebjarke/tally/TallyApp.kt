package dk.bjarkebjarke.tally

import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.home.HomeScreen
import dk.bjarkebjarke.tally.signin.NoVerifyEmailActions
import dk.bjarkebjarke.tally.signin.SignInScreen
import dk.bjarkebjarke.tally.signin.SignInUiState
import dk.bjarkebjarke.tally.signin.VerifyEmailScreen
import dk.bjarkebjarke.tally.signin.VerifyEmailUiState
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
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    onInviteClose: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TallyApp(
        state,
        modifier,
        signIn = signIn,
        verifyEmail = verifyEmail,
        household = household,
        pendingInvite = pendingInvite,
        join = join,
        onInviteClose = onInviteClose,
        onAcknowledgeNotice = viewModel::acknowledgeNotice,
    )
}

/**
 * The stateless root: one Navigation 3 [NavDisplay] whose back stack is the step the start-up gates chose (P10). A
 * changed step replaces the stack, so Back never returns to a passed gate; with one entry, system Back leaves the app.
 * The home pushes the household screen ([household], M1-19.3), and its Back pops to the home. A [pendingInvite] (the
 * code of an opened invite link, M1-20.1) puts the join screen ([join]) over the home, and only over the home: the
 * sign-in, verification and name gates come first and the code waits; closing it is [onInviteClose].
 */
@Composable
fun TallyApp(
    state: StartUiState,
    modifier: Modifier = Modifier,
    darkTheme: Boolean = isSystemInDarkTheme(),
    signIn: @Composable () -> Unit = { SignInScreen(SignInUiState(), {}, {}, {}) },
    verifyEmail: @Composable () -> Unit = { VerifyEmailScreen(VerifyEmailUiState(), NoVerifyEmailActions) },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    onInviteClose: () -> Unit = {},
    onAcknowledgeNotice: () -> Unit = {},
) {
    TallyTheme(darkTheme) {
        Surface(modifier.fillMaxSize()) {
            if (state is StartUiState.Ready) {
                // Saved across a recreated activity (R1-05), reset by a new step; closing it twice is harmless (R1-04).
                var householdOpen by rememberSaveable(state.route) { mutableStateOf(false) }
                val onHome = householdOpen && state.route is StartStep.Home
                val invite = pendingInvite?.takeIf { state.route is StartStep.Home }
                val backStack: List<Any> =
                    buildList {
                        add(state.route)
                        if (onHome) add(HouseholdKey)
                        if (invite != null) add(JoinKey(invite))
                    }
                NavDisplay(
                    backStack = backStack,
                    onBack = { if (invite != null) onInviteClose() else householdOpen = false },
                    entryProvider =
                        entryProvider {
                            entry<StartStep.Update> { UpdateScreen() }
                            entry<StartStep.SignIn> { signIn() }
                            entry<StartStep.VerifyEmail> { verifyEmail() }
                            entry<StartStep.EnterName> { StepPlaceholder(R.string.gate_name_title) }
                            entry<StartStep.Notice> { key ->
                                StepPlaceholder(noticeTitle(key.notice)) {
                                    Button(onAcknowledgeNotice) { Text(stringResource(R.string.gate_notice_ok)) }
                                }
                            }
                            entry<StartStep.Home> { HomeScreen(onHousehold = { householdOpen = true }) }
                            entry<HouseholdKey> { household { householdOpen = false } }
                            entry<JoinKey> { key -> join(key.code, onInviteClose) }
                        },
                )
            }
        }
    }
}

/** The household screen's place on the back stack above the home (M1-19.3). */
private data object HouseholdKey

/** The join screen's place on the back stack above the home (M1-20.1): one entry per invite code. */
private data class JoinKey(
    val code: String,
)

@StringRes
private fun noticeTitle(notice: HouseholdNotice): Int =
    when (notice) {
        is HouseholdNotice.Removed -> R.string.gate_notice_removed
        is HouseholdNotice.HouseholdDeleted -> R.string.gate_notice_deleted
    }

/**
 * A gate step until its screen exists (M1-39 name, M1-21 notices): its title, and below it the step's [action] (the
 * notice step's acknowledge, M1-186).
 */
@Composable
private fun StepPlaceholder(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier.fillMaxSize().safeDrawingPadding().padding(Sizes.screenGutter),
        verticalArrangement = Arrangement.spacedBy(Spacing.l, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(title),
            Modifier.semantics { heading() },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.headlineSmall,
        )
        action()
    }
}

@Preview(locale = "da")
@PreviewLightDark
@Composable
private fun SignInPreview() {
    TallyApp(StartUiState.Ready(StartStep.SignIn))
}
