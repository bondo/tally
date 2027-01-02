package dk.bjarkebjarke.tally

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dk.bjarkebjarke.tally.account.DeleteAccountActions
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.home.ListsActions
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.start.StartUiState

// TallyApp with no-op callbacks for the emulator tests (M2-89, bug #945); the unit tests have their own copy.

@Composable
fun TallyAppNoOps(
    state: StartUiState,
    modifier: Modifier = Modifier,
    darkTheme: Boolean = isSystemInDarkTheme(),
    signIn: @Composable () -> Unit = {
        dk.bjarkebjarke.tally.signin
            .SignInScreen(
                dk.bjarkebjarke.tally.signin
                    .SignInUiState(),
                {},
                {},
                {},
            )
    },
    verifyEmail: @Composable () -> Unit = {
        dk.bjarkebjarke.tally.signin.VerifyEmailScreen(
            dk.bjarkebjarke.tally.signin
                .VerifyEmailUiState(),
            dk.bjarkebjarke.tally.signin.NoVerifyEmailActions,
        )
    },
    enterName: @Composable () -> Unit = {
        dk.bjarkebjarke.tally.start.NameStepScreen(
            dk.bjarkebjarke.tally.start
                .NameStepUiState(),
            dk.bjarkebjarke.tally.start
                .NameStepActions({}, {}, {}),
        )
    },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    onInviteClose: () -> Unit = {},
    account: (
        @Composable (
            onBack: () -> Unit,
            onChangePassword: () -> Unit,
            onTurnOnTwoStep: () -> Unit,
            onHousehold: () -> Unit,
        ) -> Unit
    )? = null,
    changePassword: @Composable (onClose: () -> Unit) -> Unit = {},
    totpEnrol: @Composable (onClose: () -> Unit) -> Unit = {},
    avatarInitial: () -> String = { "" },
    lists: ListsUiState = ListsUiState.Loaded(emptyList()),
    onAcknowledgeNotice: (HouseholdNotice) -> Unit = {},
    finishActions: DeleteAccountActions = DeleteAccountActions({}, {}, {}, {}, {}, {}),
    onDismissTransferFirst: () -> Unit = {},
    onCreateList: () -> Unit = {},
    createList: @Composable (onCreated: (String) -> Unit) -> Unit = {},
    openList: @Composable (id: String, onBack: () -> Unit, onShowLists: () -> Unit) -> Unit = { _, _, _ -> },
) = TallyApp(
    state,
    onInviteClose = onInviteClose,
    onListLeft = {},
    onAcknowledgeNotice = onAcknowledgeNotice,
    finishActions = finishActions,
    onDismissTransferFirst = onDismissTransferFirst,
    listsActions = ListsActions(onCreateList, {}, {}, {}, {}),
    modifier = modifier,
    darkTheme = darkTheme,
    signIn = signIn,
    verifyEmail = verifyEmail,
    enterName = enterName,
    household = household,
    pendingInvite = pendingInvite,
    join = join,
    account = account,
    changePassword = changePassword,
    totpEnrol = totpEnrol,
    avatarInitial = avatarInitial,
    lists = lists,
    createList = createList,
    openList = openList,
)

@Composable
fun TallyAppNoOps(
    viewModel: dk.bjarkebjarke.tally.start.StartViewModel,
    modifier: Modifier = Modifier,
    signIn: @Composable () -> Unit = {
        dk.bjarkebjarke.tally.signin
            .SignInScreen(
                dk.bjarkebjarke.tally.signin
                    .SignInUiState(),
                {},
                {},
                {},
            )
    },
    enterName: @Composable () -> Unit = {
        dk.bjarkebjarke.tally.start.NameStepScreen(
            dk.bjarkebjarke.tally.start
                .NameStepUiState(),
            dk.bjarkebjarke.tally.start
                .NameStepActions({}, {}, {}),
        )
    },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    account: (
        @Composable (
            onBack: () -> Unit,
            onChangePassword: () -> Unit,
            onTurnOnTwoStep: () -> Unit,
            onHousehold: () -> Unit,
        ) -> Unit
    )? = null,
    changePassword: @Composable (onClose: () -> Unit) -> Unit = {},
    totpEnrol: @Composable (onClose: () -> Unit) -> Unit = {},
    avatarInitial: () -> String = { "" },
    lists: ListsUiState = ListsUiState.Loaded(emptyList()),
    createList: @Composable (onCreated: (String) -> Unit) -> Unit = {},
    openList: @Composable (id: String, onBack: () -> Unit, onShowLists: () -> Unit) -> Unit = { _, _, _ -> },
) = TallyApp(
    viewModel,
    onInviteClose = {},
    onListLeft = {},
    listsActions = ListsActions({}, {}, {}, {}, {}),
    modifier = modifier,
    signIn = signIn,
    enterName = enterName,
    household = household,
    pendingInvite = pendingInvite,
    join = join,
    account = account,
    changePassword = changePassword,
    totpEnrol = totpEnrol,
    avatarInitial = avatarInitial,
    lists = lists,
    createList = createList,
    openList = openList,
)
