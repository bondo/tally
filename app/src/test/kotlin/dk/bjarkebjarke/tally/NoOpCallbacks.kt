package dk.bjarkebjarke.tally

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dk.bjarkebjarke.tally.account.AccountActions
import dk.bjarkebjarke.tally.account.DeleteAccountActions
import dk.bjarkebjarke.tally.account.ExportActions
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.MoveStep
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.home.Heard
import dk.bjarkebjarke.tally.home.HomeScreen
import dk.bjarkebjarke.tally.home.ListsActions
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.household.HouseholdActions
import dk.bjarkebjarke.tally.household.ManageActions
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.Moved
import dk.bjarkebjarke.tally.openlist.OpenListNotice
import dk.bjarkebjarke.tally.openlist.OpenListScreen
import dk.bjarkebjarke.tally.openlist.OpenListUiState
import dk.bjarkebjarke.tally.openlist.ShareKind
import dk.bjarkebjarke.tally.secondfactor.SecondFactorSlot
import dk.bjarkebjarke.tally.start.StartUiState

// Tests that do not look at a callback pass these explicitly: the screens have no no-op defaults (M2-89, bug #945).

@Composable
fun HomeScreenNoOps(
    modifier: Modifier = Modifier,
    state: ListsUiState = ListsUiState.Loaded(emptyList()),
    onCreateList: () -> Unit = {},
    onSort: (ListSort) -> Unit = {},
    onOpenList: (String) -> Unit = {},
    onHousehold: () -> Unit = {},
    avatarInitial: String = "",
    onAccount: (() -> Unit)? = null,
    notice: HomeNotice? = null,
    onRetry: () -> Unit = {},
    onShowType: (ListTypeFilter) -> Unit = {},
    heard: Heard = Heard(),
    onOpenArchive: () -> Unit = {},
) = HomeScreen(
    ListsActions(onCreateList, onSort, onRetry, onShowType, {}, heard),
    onOpenList,
    onHousehold,
    onOpenArchive,
    modifier,
    state,
    avatarInitial,
    onAccount,
    notice,
)

@Composable
fun OpenListScreenNoOps(
    state: OpenListUiState,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onSetHave: (String, Boolean) -> Unit = { _, _ -> },
    onEditItem: (String) -> Unit = {},
    onAddItem: () -> Unit = {},
    onFilter: (ItemFilter) -> Unit = {},
    onRename: (String) -> Unit = {},
    onDelete: (String, Int) -> Unit = { _, _ -> },
    onShare: ((ShareKind, String) -> Unit)? = { _, _ -> },
    onPin: (Boolean) -> Unit = {},
    onArchive: (Boolean) -> Unit = {},
    onUndo: () -> Unit = {},
    onDismissNotice: () -> Unit = {},
    banner: BannerState = BannerState.None,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    notice: OpenListNotice? = null,
    onStep: (Boolean) -> Unit = {},
    onSort: () -> Unit = {},
    fetching: Boolean = false,
    listName: String? = null,
    onMove: (String, MoveStep) -> Unit = { _, _ -> },
    moved: Moved? = null,
) = OpenListScreen(
    state,
    onBack,
    onSetHave,
    onEditItem,
    onAddItem,
    onFilter,
    onRename,
    onDelete,
    onShare,
    onPin,
    onArchive,
    onUndo,
    onDismissNotice,
    onStep,
    onSort,
    onMove,
    modifier,
    banner,
    snackbar,
    notice,
    fetching = fetching,
    listName = listName,
    moved = moved,
)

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
    finishSecondFactor: SecondFactorSlot = { _, content -> content() },
    avatarInitial: () -> String = { "" },
    lists: ListsUiState = ListsUiState.Loaded(emptyList()),
    onAcknowledgeNotice: (HouseholdNotice) -> Unit = {},
    finishActions: DeleteAccountActions = DeleteAccountActions({}, {}, {}, {}, {}, {}),
    onDismissTransferFirst: () -> Unit = {},
    onCreateList: () -> Unit = {},
    onListsShowing: (Boolean) -> Unit = {},
    homeNotice: HomeNotice? = null,
    createList: @Composable (onCreated: (String) -> Unit) -> Unit = {},
    openList: @Composable (id: String, onBack: () -> Unit, onShowLists: () -> Unit) -> Unit = { _, _, _ -> },
) = TallyApp(
    state,
    onInviteClose = onInviteClose,
    onListLeft = {},
    onAcknowledgeNotice = onAcknowledgeNotice,
    finishActions = finishActions,
    onDismissTransferFirst = onDismissTransferFirst,
    listsActions = ListsActions(onCreateList, {}, {}, {}, onListsShowing),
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
    finishSecondFactor = finishSecondFactor,
    avatarInitial = avatarInitial,
    lists = lists,
    homeNotice = homeNotice,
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
    finishSecondFactor: SecondFactorSlot = { _, content -> content() },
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
    finishSecondFactor = finishSecondFactor,
    avatarInitial = avatarInitial,
    lists = lists,
    createList = createList,
    openList = openList,
)

// The action bundles have no no-op defaults either (M2-89.1): tests that do not look at them pass these.

fun noOpAccountActions(onBack: () -> Unit = {}) = AccountActions(onBack, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

val NoOpDeleteActions = DeleteAccountActions({}, {}, {}, {}, {}, {})
val NoOpExportActions = ExportActions({}, {}, {}, {})
val NoOpManageActions = ManageActions({}, {}, {})

fun noOpHouseholdActions() = HouseholdActions({}, {}, {}, {}, {}, {}, {}, NoOpManageActions, {})
