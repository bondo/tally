package dk.bjarkebjarke.tally

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dk.bjarkebjarke.tally.account.AccountActions
import dk.bjarkebjarke.tally.account.AccountScreen
import dk.bjarkebjarke.tally.account.AccountUiState
import dk.bjarkebjarke.tally.account.DeleteAccountActions
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.account.ExportActions
import dk.bjarkebjarke.tally.account.ExportUiState
import dk.bjarkebjarke.tally.account.YourNameActions
import dk.bjarkebjarke.tally.account.YourNameUiState
import dk.bjarkebjarke.tally.home.HomeScreen
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.household.ManageActions
import dk.bjarkebjarke.tally.openlist.OpenListScreen
import dk.bjarkebjarke.tally.openlist.OpenListUiState
import dk.bjarkebjarke.tally.start.StartUiState

// Tests that do not look at a callback pass these explicitly: the screens have no no-op defaults (M2-89, bug #945).

val NoOpDeleteActions = DeleteAccountActions({}, {}, {}, {}, {}, {})
val NoOpExportActions = ExportActions({}, {}, {}, {})
val NoOpManageActions = ManageActions({}, {}, {})

@Composable
fun HomeScreenNoOps(
    modifier: Modifier = Modifier,
    state: ListsUiState = ListsUiState.Loaded(emptyList()),
    onCreateList: () -> Unit = {},
    onOpenList: (String) -> Unit = {},
    onHousehold: () -> Unit = {},
    avatarInitial: String = "",
    onAccount: (() -> Unit)? = null,
) = HomeScreen(onCreateList, onOpenList, onHousehold, modifier, state, avatarInitial, onAccount)

@Composable
fun OpenListScreenNoOps(
    state: OpenListUiState,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onSetHave: (String, Boolean) -> Unit = { _, _ -> },
    onEditItem: (String) -> Unit = {},
    onAddItem: () -> Unit = {},
    onShowOnlyMissing: (Boolean) -> Unit = {},
    onRename: (String) -> Unit = {},
    onDelete: (String, Int) -> Unit = { _, _ -> },
    offline: Boolean = false,
) = OpenListScreen(
    state,
    onBack,
    onSetHave,
    onEditItem,
    onAddItem,
    onShowOnlyMissing,
    onRename,
    onDelete,
    modifier,
    offline,
)

@Composable
fun AccountScreenNoOps(
    state: AccountUiState,
    actions: AccountActions,
    name: YourNameUiState,
    nameActions: YourNameActions,
    modifier: Modifier = Modifier,
    deleting: DeleteAccountUiState = DeleteAccountUiState(),
    deleteActions: DeleteAccountActions = NoOpDeleteActions,
    exporting: ExportUiState = ExportUiState(),
    exportActions: ExportActions = NoOpExportActions,
) = AccountScreen(state, actions, name, nameActions, deleteActions, exportActions, modifier, deleting, exporting)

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
                .NameStepActions({}, {}),
        )
    },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    onInviteClose: () -> Unit = {},
    account: (@Composable (onBack: () -> Unit, onChangePassword: () -> Unit, onHousehold: () -> Unit) -> Unit)? = null,
    changePassword: @Composable (onClose: () -> Unit) -> Unit = {},
    avatarInitial: () -> String = { "" },
    lists: ListsUiState = ListsUiState.Loaded(emptyList()),
    onAcknowledgeNotice: () -> Unit = {},
    finishActions: DeleteAccountActions = NoOpDeleteActions,
    onDismissTransferFirst: () -> Unit = {},
    onCreateList: () -> Unit = {},
    createList: @Composable (onCreated: (String) -> Unit) -> Unit = {},
    openList: @Composable (id: String, onBack: () -> Unit) -> Unit = { _, _ -> },
) = TallyApp(
    state,
    onInviteClose = onInviteClose,
    onAcknowledgeNotice = onAcknowledgeNotice,
    finishActions = finishActions,
    onDismissTransferFirst = onDismissTransferFirst,
    onCreateList = onCreateList,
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
                .NameStepActions({}, {}),
        )
    },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    account: (@Composable (onBack: () -> Unit, onChangePassword: () -> Unit, onHousehold: () -> Unit) -> Unit)? = null,
    changePassword: @Composable (onClose: () -> Unit) -> Unit = {},
    avatarInitial: () -> String = { "" },
    lists: ListsUiState = ListsUiState.Loaded(emptyList()),
    createList: @Composable (onCreated: (String) -> Unit) -> Unit = {},
    openList: @Composable (id: String, onBack: () -> Unit) -> Unit = { _, _ -> },
) = TallyApp(
    viewModel,
    onInviteClose = {},
    onCreateList = {},
    modifier = modifier,
    signIn = signIn,
    enterName = enterName,
    household = household,
    pendingInvite = pendingInvite,
    join = join,
    account = account,
    changePassword = changePassword,
    avatarInitial = avatarInitial,
    lists = lists,
    createList = createList,
    openList = openList,
)
