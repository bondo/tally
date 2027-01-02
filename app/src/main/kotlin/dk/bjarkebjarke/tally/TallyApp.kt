package dk.bjarkebjarke.tally

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import dk.bjarkebjarke.tally.account.CloseWhenLeft
import dk.bjarkebjarke.tally.account.DeleteAccountActions
import dk.bjarkebjarke.tally.account.DeleteAccountDialogs
import dk.bjarkebjarke.tally.account.DeleteAccountStep
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.home.ArchivedRoute
import dk.bjarkebjarke.tally.home.CloseWhenNoneArchived
import dk.bjarkebjarke.tally.home.HomeScreen
import dk.bjarkebjarke.tally.home.ListsActions
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.home.heldListRows
import dk.bjarkebjarke.tally.household.HouseholdNoticeDialog
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.secondfactor.SecondFactorSlot
import dk.bjarkebjarke.tally.signin.NoVerifyEmailActions
import dk.bjarkebjarke.tally.signin.SignInScreen
import dk.bjarkebjarke.tally.signin.SignInUiState
import dk.bjarkebjarke.tally.signin.VerifyEmailScreen
import dk.bjarkebjarke.tally.signin.VerifyEmailUiState
import dk.bjarkebjarke.tally.start.NameStepActions
import dk.bjarkebjarke.tally.start.NameStepScreen
import dk.bjarkebjarke.tally.start.NameStepUiState
import dk.bjarkebjarke.tally.start.ResumeState
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.start.StartViewModel
import kotlinx.coroutines.flow.first

/** Account as the app hosts it: its Back and what its rows open (Change password, two-step, household). */
typealias AccountHost =
    @Composable (
        onBack: () -> Unit,
        onChangePassword: () -> Unit,
        onTurnOnTwoStep: () -> Unit,
        onHousehold: () -> Unit,
    ) -> Unit

/** The app root: collects the start-up state of [viewModel] (checklist sections 1 and 2: state hoisted to the root). */
@Composable
fun TallyApp(
    viewModel: StartViewModel,
    onInviteClose: () -> Unit,
    onListLeft: (id: String) -> Unit,
    listsActions: ListsActions,
    modifier: Modifier = Modifier,
    signIn: @Composable () -> Unit = { SignInScreen(SignInUiState(), {}, {}, {}) },
    verifyEmail: @Composable () -> Unit = { VerifyEmailScreen(VerifyEmailUiState(), NoVerifyEmailActions) },
    enterName: @Composable () -> Unit = { NameStepScreen(NameStepUiState(), NameStepActions({}, {}, {})) },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    account: AccountHost? = null,
    changePassword: @Composable (onClose: () -> Unit) -> Unit = {},
    totpEnrol: @Composable (onClose: () -> Unit) -> Unit = {},
    finishSecondFactor: SecondFactorSlot = { _, content -> content() },
    avatarInitial: () -> String = { "" },
    lists: ListsUiState = ListsUiState.Loaded(emptyList()),
    createList: @Composable (onCreated: (String) -> Unit) -> Unit = {},
    openList: @Composable (id: String, onBack: () -> Unit, onShowLists: () -> Unit) -> Unit = { _, _, _ -> },
    homeNotice: HomeNotice? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CloseWhenLeft(viewModel.deletion) { (it as? ResumeState.Blocked)?.ui?.step == DeleteAccountStep.NextDay }
    // M2-21.2 (#713): each start value reaches the list delete's resume only after the frame that shows it, so a
    // home that still waits for its lists is not shown yet (M2-46).
    LaunchedEffect(state) {
        val value = state
        snapshotFlow { viewModel.homeWait.over || !value.isHome() }.first { it }
        withFrameNanos {}
        viewModel.shown(value)
    }
    TallyApp(
        state,
        modifier = modifier,
        signIn = signIn,
        verifyEmail = verifyEmail,
        enterName = enterName,
        household = household,
        pendingInvite = pendingInvite,
        join = join,
        onInviteClose = onInviteClose,
        account = account,
        changePassword = changePassword,
        totpEnrol = totpEnrol,
        finishSecondFactor = finishSecondFactor,
        avatarInitial = avatarInitial,
        lists = lists,
        homeWait = viewModel.homeWait,
        onAcknowledgeNotice = viewModel::acknowledgeNotice,
        finishActions = viewModel.finishActions,
        onDismissTransferFirst = viewModel::transferFirstSeen,
        listsActions = listsActions,
        createList = createList,
        openList = openList,
        onListLeft = onListLeft,
        homeNotice = homeNotice,
    )
}

/**
 * The stateless root: one Navigation 3 [NavDisplay] whose back stack is the step the start-up gates chose (P10). A
 * changed step replaces the stack, so Back never returns to a passed gate; with one entry, system Back leaves the app.
 * The home pushes the household screen ([household], M1-19.3) or Account ([account], M1-123, opened by the avatar
 * that shows [avatarInitial]; without [account] there is no avatar), and their Back pops to the home. Account pushes
 * [changePassword] (M1-22.3) or [totpEnrol] (M2-49.5.5), whose Back returns to Account, or the household screen (its
 * Household row, M2-181.1, and wireframe 38's "Go to household", M1-32.6), whose Back returns to the home. Behind a
 * household notice the home shows the avatar too, inert like its household icon, so the top bar does not change on
 * OK.
 * A start made while a sign-out runs shows Account alone, with no back stack, till the gates answer ([BeforeTheGates]).
 * The home also pushes the archived lists (LIST-06.2), where an opened list's Back returns. [onListLeft] runs as an
 * open list is left, by its own Back or the system's, before it fades out.
 * A [pendingInvite] (the code of an opened invite link, M1-20) puts the join screen ([join]) over the home, and only
 * over the home: the sign-in, verification and name gates come first and the code waits; closing it is [onInviteClose].
 * The name step ([enterName], M1-39.2) has no back arrow: system Back on it leaves the app.
 */
@Composable
fun TallyApp(
    state: StartUiState,
    onInviteClose: () -> Unit,
    onListLeft: (id: String) -> Unit,
    onAcknowledgeNotice: (HouseholdNotice) -> Unit,
    onDismissTransferFirst: () -> Unit,
    listsActions: ListsActions,
    finishActions: DeleteAccountActions,
    modifier: Modifier = Modifier,
    darkTheme: Boolean = isSystemInDarkTheme(),
    signIn: @Composable () -> Unit = { SignInScreen(SignInUiState(), {}, {}, {}) },
    verifyEmail: @Composable () -> Unit = { VerifyEmailScreen(VerifyEmailUiState(), NoVerifyEmailActions) },
    enterName: @Composable () -> Unit = { NameStepScreen(NameStepUiState(), NameStepActions({}, {}, {})) },
    household: @Composable (onBack: () -> Unit) -> Unit = {},
    pendingInvite: String? = null,
    join: @Composable (code: String, onClose: () -> Unit) -> Unit = { _, _ -> },
    account: AccountHost? = null,
    changePassword: @Composable (onClose: () -> Unit) -> Unit = {},
    totpEnrol: @Composable (onClose: () -> Unit) -> Unit = {},
    finishSecondFactor: SecondFactorSlot = { _, content -> content() },
    avatarInitial: () -> String = { "" },
    lists: ListsUiState = ListsUiState.Loaded(emptyList()),
    createList: @Composable (onCreated: (String) -> Unit) -> Unit = {},
    openList: @Composable (id: String, onBack: () -> Unit, onShowLists: () -> Unit) -> Unit = { _, _, _ -> },
    homeNotice: HomeNotice? = null,
    homeWait: HomeWait = remember { HomeWait() },
) {
    val drawHome = drawsHome(state, lists, homeWait)
    // M2-41 (#713): fully drawn is the first frame of a Ready state, never the Loading background; on the home (also
    // behind a notice) it also waits for the Lists overview's first value, from the cache or the server (M2-29).
    // The lambda captures a Boolean, so it is one instance until it changes (a new instance restarts the reporter).
    val ready = isFullyDrawn(state, lists)
    ReportDrawnWhen { ready }
    TallyTheme(darkTheme) {
        AppSurface(modifier) {
            BeforeTheGates(state, finishActions, finishSecondFactor, account)
            if (state is StartUiState.Ready) {
                // Saved across a recreated activity (R1-05), reset by a new step; closing it twice is harmless (R1-04).
                var opened by rememberSaveable(state.route) { mutableStateOf(Opened.None) }
                // M2-30.4: the list just created, open above the home (its screen is M2-31's; a stub until then).
                var openedList by rememberSaveable(state.route) { mutableStateOf<String?>(null) }

                val close = { screen: Opened -> if (opened == screen) opened = screen.back }
                val open = { screen: Opened -> opened = screen }
                val show = { id: String -> openedList = id }
                val leave = { id: String ->
                    onListLeft(id)
                    openedList = null
                }
                val invite = pendingInvite?.takeIf { state.route is StartStep.Home }
                TransferFirstAfterResume(state, onDismissTransferFirst) { open(Opened.Household) }
                // LIST-06.4: the Archived screen with no list left closes, also from under an open list
                CloseWhenNoneArchived(opened == Opened.Archived, lists) { close(Opened.Archived) }
                NavDisplay(
                    backStack = backStackOf(state.route, account != null, opened, openedList, invite),
                    onBack = { if (invite != null) onInviteClose() else openedList?.let(leave) ?: close(opened) },
                    entryProvider =
                        entryProvider {
                            gateEntries(signIn, verifyEmail, enterName)
                            entry<StartStep.Notice> { key ->
                                ReportShown(listsActions.onShown)
                                NoticeOverHome(key.notice, lists, avatarInitial(), account != null, onAcknowledgeNotice)
                            }
                            entry<StartStep.Home> {
                                HomeEntry(
                                    drawHome,
                                    lists,
                                    listsActions,
                                    avatarInitial(),
                                    onOpenList = show,
                                    hasAccount = account != null,
                                    onOpen = open,
                                    homeNotice = homeNotice,
                                    createList = createList,
                                )
                            }
                            entry<ArchivedKey> {
                                ArchivedRoute(lists, listsActions, homeNotice, show) { close(Opened.Archived) }
                            }
                            entry<OpenListKey> { key -> OpenListEntry(openList, key.id, close) { leave(key.id) } }
                            entry<HouseholdKey> { household { close(Opened.Household) } }
                            entry<JoinKey> { key -> join(key.code, onInviteClose) }
                            entry<AccountKey> { AccountEntry(account, { close(Opened.Account) }, open) }
                            entry<ChangePasswordKey> { changePassword { close(Opened.ChangePassword) } }
                            entry<TotpEnrolKey> { totpEnrol { close(Opened.TotpEnrol) } }
                        },
                )
            }
        }
    }
}

/** The open list, left through [onClose]; after an archive the Archived screen under it closes too (LIST-06.1). */
@Composable
private fun OpenListEntry(
    openList: @Composable (id: String, onBack: () -> Unit, onShowLists: () -> Unit) -> Unit,
    id: String,
    close: (Opened) -> Unit,
    onClose: () -> Unit,
) = openList(id, onClose) {
    onClose()
    close(Opened.Archived)
}

/**
 * The back stack: the step, then on the home what it opened ([opened] when there is an Account to open, or it is the
 * household or the Archived screen; [openedList]), then an invite's join screen.
 */
private fun backStackOf(
    route: Any,
    hasAccount: Boolean,
    opened: Opened,
    openedList: String?,
    invite: String?,
): List<Any> =
    buildList {
        add(route)
        if (route is StartStep.Home) {
            if (hasAccount || opened == Opened.Household || opened == Opened.Archived) addAll(opened.keys)
            openedList?.let { add(OpenListKey(it)) }
        }
        invite?.let { add(JoinKey(it)) }
    }

/** Ready, and on the home (also behind a notice) with the Lists overview's first value in (M2-29, #713). */
private fun isFullyDrawn(
    state: StartUiState,
    lists: ListsUiState,
): Boolean {
    if (state !is StartUiState.Ready) return false
    val onHome = state.route is StartStep.Home || state.route is StartStep.Notice
    return !onHome || lists !is ListsUiState.Loading
}

/** Account, whose rows [open] the screens above it. */
@Composable
private fun AccountEntry(
    account: AccountHost?,
    onBack: () -> Unit,
    open: (Opened) -> Unit,
) {
    account?.invoke(
        onBack,
        { open(Opened.ChangePassword) },
        { open(Opened.TotpEnrol) },
        { open(Opened.Household) },
    )
}

/** The home with the create-list screen over it; the open list's stamp moves it up only when no open animation runs. */
@Composable
private fun HomeEntry(
    draw: Boolean,
    lists: ListsUiState,
    actions: ListsActions,
    avatarInitial: String,
    onOpenList: (String) -> Unit,
    hasAccount: Boolean,
    onOpen: (Opened) -> Unit,
    homeNotice: HomeNotice?,
    createList: @Composable (onCreated: (String) -> Unit) -> Unit,
) {
    ReportShown(actions.onShown) // before the wait below: the read it waits for starts with this
    if (!draw) return
    HomeScreen(
        state = heldListRows(lists),
        actions = actions,
        onOpenList = onOpenList,
        onHousehold = { onOpen(Opened.Household) },
        avatarInitial = avatarInitial,
        onAccount = if (hasAccount) ({ onOpen(Opened.Account) }) else null,
        notice = homeNotice,
        onOpenArchive = { onOpen(Opened.Archived) },
    )
    createList(onOpenList)
}

/** The home, inert, behind a household notice: its avatar shows when there is an Account screen to open. */
@Composable
private fun NoticeOverHome(
    notice: HouseholdNotice,
    lists: ListsUiState,
    avatarInitial: String,
    hasAccount: Boolean,
    onAcknowledge: (HouseholdNotice) -> Unit,
) {
    HomeScreen(
        state = lists,
        actions = ListsActions({}, {}, {}, {}, {}),
        onOpenList = {},
        onHousehold = {},
        onOpenArchive = {},
        avatarInitial = avatarInitial,
        onAccount = if (hasAccount) ({}) else null,
    )
    HouseholdNoticeDialog(notice) { onAcknowledge(notice) }
}

/**
 * Wireframe 38 after the start's finish of a deletion (M1-32.8), only when [state] asks for it and only on the home; Go
 * to household opens the household screen over the home.
 */
@Composable
private fun TransferFirstAfterResume(
    state: StartUiState.Ready,
    onDismiss: () -> Unit,
    onHousehold: () -> Unit,
) {
    if (!state.transferFirst || state.route !is StartStep.Home) return
    val actions =
        DeleteAccountActions(onDismiss, {}, {}, {}, {}) {
            onDismiss()
            onHousehold()
        }
    DeleteAccountDialogs(DeleteAccountUiState(step = DeleteAccountStep.TransferFirst), actions)
}

/** The household screen's place on the back stack above the home (M1-19.3). */
private data object HouseholdKey

/** The Archived screen's place on the back stack above the home (LIST-06.2). */
private data object ArchivedKey

/** The join screen's place on the back stack above the home (M1-20): one entry per invite code. */
private data class JoinKey(
    val code: String,
)

/** The open list's place on the back stack above the home (M2-30.4; the screen itself is M2-31). */
private data class OpenListKey(
    val id: String,
)

/** The Account screen's place on the back stack above the home (M1-123). */
private data object AccountKey

/** The change password screen's place on the back stack above Account (M1-22.3). */
private data object ChangePasswordKey

/** The two-step verification enrol screen's place on the back stack above Account (M2-49.5.5). */
private data object TotpEnrolKey

/** What is open over the home ([keys] on the back stack) and what Back returns to: Account under Change password. */
private enum class Opened(
    val keys: List<Any>,
) {
    None(emptyList()),
    Household(listOf(HouseholdKey)),
    Archived(listOf(ArchivedKey)),
    Account(listOf(AccountKey)),
    ChangePassword(listOf(AccountKey, ChangePasswordKey)),
    TotpEnrol(listOf(AccountKey, TotpEnrolKey)),
    ;

    val back: Opened get() = if (this == ChangePassword || this == TotpEnrol) Account else None
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun SignInPreview() {
    TallyApp(
        StartUiState.Ready(StartStep.SignIn),
        onInviteClose = {},
        onListLeft = {},
        onAcknowledgeNotice = {},
        onDismissTransferFirst = {},
        listsActions = ListsActions({}, {}, {}, {}, {}),
        finishActions = DeleteAccountActions({}, {}, {}, {}, {}, {}),
    )
}
