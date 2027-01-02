package dk.bjarkebjarke.tally

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import dk.bjarkebjarke.tally.account.AccountScreens
import dk.bjarkebjarke.tally.account.AccountViewModel
import dk.bjarkebjarke.tally.account.ChangePasswordViewModel
import dk.bjarkebjarke.tally.account.DeleteAccountViewModel
import dk.bjarkebjarke.tally.account.ExportViewModel
import dk.bjarkebjarke.tally.account.HouseholdRowViewModel
import dk.bjarkebjarke.tally.account.ProfileModels
import dk.bjarkebjarke.tally.account.YourNameViewModel
import dk.bjarkebjarke.tally.account.avatarInitialOf
import dk.bjarkebjarke.tally.connectivity.OfflineBannerViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.household.InviteLink
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.home.CreateListRoute
import dk.bjarkebjarke.tally.home.CreateListViewModel
import dk.bjarkebjarke.tally.home.ListsViewModel
import dk.bjarkebjarke.tally.home.areRead
import dk.bjarkebjarke.tally.home.listsActions
import dk.bjarkebjarke.tally.home.nameOf
import dk.bjarkebjarke.tally.home.sharingOf
import dk.bjarkebjarke.tally.household.HouseholdRoute
import dk.bjarkebjarke.tally.household.HouseholdViewModel
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.join.JoinRoute
import dk.bjarkebjarke.tally.join.JoinViewModel
import dk.bjarkebjarke.tally.join.PendingInvite
import dk.bjarkebjarke.tally.join.closeInvite
import dk.bjarkebjarke.tally.openlist.DeleteListRoute
import dk.bjarkebjarke.tally.openlist.DeleteListViewModel
import dk.bjarkebjarke.tally.openlist.OpenListRoute
import dk.bjarkebjarke.tally.openlist.OpenListViewModel
import dk.bjarkebjarke.tally.openlist.RenameListRoute
import dk.bjarkebjarke.tally.openlist.RenameListViewModel
import dk.bjarkebjarke.tally.openlist.ShareKind
import dk.bjarkebjarke.tally.openlist.ShareListRoute
import dk.bjarkebjarke.tally.openlist.ShareListViewModel
import dk.bjarkebjarke.tally.openlist.SharingFailedMessage
import dk.bjarkebjarke.tally.openlist.deleteEnded
import dk.bjarkebjarke.tally.openlist.sharingFailed
import dk.bjarkebjarke.tally.openlist.showsShared
import dk.bjarkebjarke.tally.secondfactor.SecondFactorHost
import dk.bjarkebjarke.tally.secondfactor.SecondFactorRoute
import dk.bjarkebjarke.tally.secondfactor.SecondFactorSlot
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
import dk.bjarkebjarke.tally.session.StartedActivity
import dk.bjarkebjarke.tally.signin.CreateAccountRoute
import dk.bjarkebjarke.tally.signin.CreateAccountViewModel
import dk.bjarkebjarke.tally.signin.EmailSignInActions
import dk.bjarkebjarke.tally.signin.EmailSignInRoute
import dk.bjarkebjarke.tally.signin.EmailSignInViewModel
import dk.bjarkebjarke.tally.signin.ResetPasswordRoute
import dk.bjarkebjarke.tally.signin.ResetPasswordViewModel
import dk.bjarkebjarke.tally.signin.SignInFlow
import dk.bjarkebjarke.tally.signin.SignInRoute
import dk.bjarkebjarke.tally.signin.SignInViewModel
import dk.bjarkebjarke.tally.signin.VerifyEmailGateRoute
import dk.bjarkebjarke.tally.signin.VerifyEmailRoute
import dk.bjarkebjarke.tally.signin.VerifyEmailViewModel
import dk.bjarkebjarke.tally.start.NameStepRoute
import dk.bjarkebjarke.tally.start.NameStepViewModel
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.start.StartViewModel
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import dk.bjarkebjarke.tally.totp.TotpKeyNote
import dk.bjarkebjarke.tally.totp.TotpTurnOffViewModel
import dk.bjarkebjarke.tally.totp.TwoStepModels
import dk.bjarkebjarke.tally.transition.isLeaving
import dk.bjarkebjarke.tally.transition.isTransitioning
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val start: StartViewModel by viewModels()
    private val signInModel: SignInViewModel by viewModels()
    private val emailSignInModel: EmailSignInViewModel by viewModels()
    private val secondFactorModel: SecondFactorViewModel by viewModels()
    private val createAccountModel: CreateAccountViewModel by viewModels()
    private val resetPasswordModel: ResetPasswordViewModel by viewModels()
    private val verifyEmailModel: VerifyEmailViewModel by viewModels()
    private val nameStepModel: NameStepViewModel by viewModels()
    private val householdModel: HouseholdViewModel by viewModels()
    private val joinModel: JoinViewModel by viewModels()
    private val accountModel: AccountViewModel by viewModels()
    private val yourNameModel: YourNameViewModel by viewModels()
    private val householdRowModel: HouseholdRowViewModel by viewModels()
    private val changePasswordModel: ChangePasswordViewModel by viewModels()
    private val totpEnrolModel: TotpEnrolViewModel by viewModels()
    private val totpTurnOffModel: TotpTurnOffViewModel by viewModels()
    private val deleteAccountModel: DeleteAccountViewModel by viewModels()
    private val exportModel: ExportViewModel by viewModels()
    private val listsModel: ListsViewModel by viewModels()
    private val createListModel: CreateListViewModel by viewModels()
    private val openListModel: OpenListViewModel by viewModels()
    private val offlineBannerModel: OfflineBannerViewModel by viewModels()
    private val itemSheetModel: ItemSheetViewModel by viewModels()
    private val renameListModel: RenameListViewModel by viewModels()
    private val deleteListModel: DeleteListViewModel by viewModels()
    private val shareListModel: ShareListViewModel by viewModels()

    /** The start's finish of a deletion (AUTH-04.4, M2-49.5.6) shows the code screen when its prompt needs a code. */
    private val finishSecondFactor: SecondFactorSlot = { needed, content ->
        SecondFactorHost(
            needed,
            {
                secondFactorModel.reset()
                start.secondFactorShown()
            },
            start::secondFactorDone,
            start::secondFactorExpired,
            { onBack, onDone, onStartAgain -> SecondFactorRoute(secondFactorModel, onBack, onDone, onStartAgain) },
            content,
        )
    }

    @Inject
    lateinit var startedActivity: StartedActivity

    @Inject
    lateinit var profiles: AccountProfiles

    @Inject
    lateinit var signedOutCleanup: SignedOutCleanup

    @Inject
    lateinit var pendingInvite: PendingInvite

    @Inject
    lateinit var totpKeyNote: TotpKeyNote

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingInvite.offer(intent.dataString)
    }

    override fun onStart() {
        super.onStart()
        start.foregrounded()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingInvite.code.value?.let { outState.putString(PENDING_INVITE_LINK, InviteLink.of(it)) }
        totpKeyNote.account?.let { outState.putString(TOTP_KEY_GIVEN_TO, it) }
    }

    private fun cleanUpWhenSignedOut() {
        lifecycleScope.launch {
            start.uiState.first { it is StartUiState.Ready }
            signedOutCleanup.start()
        }
    }

    /**
     * M1-20.1 (HH-03): an invite link that started the app. Not again after a recreation (rotation, theme):
     * the intent is the same one, and the join may already have ended. What the activity saved comes back, so a
     * pending code survives the process being killed. A code this process offered or cleared is not replaced by an
     * older activity's bundle (a clear stays cleared).
     */
    private fun restoreOrOffer(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            // Started afresh from Recents, the intent is the old one, so its link is not opened again (M2-316).
            val old = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
            if (!old) pendingInvite.offer(intent.dataString)
        } else {
            pendingInvite.restore(savedInstanceState.getString(PENDING_INVITE_LINK))
            totpKeyNote.restore(savedInstanceState.getString(TOTP_KEY_GIVEN_TO))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // M2-47: before super.onCreate, so the activity gets Theme.Tally (the splash theme's postSplashScreenTheme).
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.holdWhileLoading({ start.uiState.value })
        restoreOrOffer(savedInstanceState)
        // M1-89: once the start-up root is ready, the copy on the phone goes whenever nobody is signed in: at once,
        // since sign-in may be on screen and a copy left behind goes before anyone signs in (#357). The update gate's
        // read of config/app (M1-82) may still run through the Firestore instance the clear terminates (M2-45): it then
        // reads again on the new instance once the clear has ended (#407).
        cleanUpWhenSignedOut()
        // M1-88: Credential Manager opens Google's account picker in this activity while it is started.
        lifecycle.addObserver(startedActivity)
        enableEdgeToEdge()
        val accountScreens =
            AccountScreens(
                accountModel,
                ProfileModels(yourNameModel, householdRowModel),
                deleteAccountModel,
                exportModel,
                changePasswordModel,
                TwoStepModels(totpEnrolModel, totpTurnOffModel, secondFactorModel),
            )
        setContent {
            val invite by pendingInvite.code.collectAsStateWithLifecycle()
            val banner by offlineBannerModel.banner.collectAsStateWithLifecycle()
            val homeNotice by openListModel.homeNotice.collectAsStateWithLifecycle()
            val draft = createListModel.uiState.collectAsStateWithLifecycle()
            val creating by remember { derivedStateOf { draft.value != null } }
            val yourName by yourNameModel.uiState.collectAsStateWithLifecycle()
            TellOfWhatEndedAway()
            TallyApp(
                start,
                household = { onBack -> HouseholdRoute(householdModel, onBack) },
                lists = listsModel.uiState.collectAsStateWithLifecycle().value,
                listsActions = listsActions(createListModel, listsModel, offlineBannerModel.waitAnnouncement),
                createList = { onCreated ->
                    CreateListRoute(createListModel) {
                        listsModel.listCreated(it.kind)
                        onCreated(it.id)
                    }
                },
                homeNotice = homeNotice.takeIf { !creating }, // it would run out behind the dialog
                openList = { id, onBack, onShowLists -> OpenListContent(id, onBack, onShowLists, banner) },
                // a shared list, as its delete is sent
                onListLeft = { id -> if (deleteListModel.left(id)) deletedHere(id) },
                pendingInvite = invite,
                join = { code, onClose -> JoinRoute(joinModel, code, onClose) },
                onInviteClose = { closeInvite(joinModel, pendingInvite) },
                account = { onBack, onChangePassword, onTurnOnTwoStep, onHousehold ->
                    accountScreens.Account(onBack, onChangePassword, onTurnOnTwoStep, onHousehold)
                },
                changePassword = { onClose -> accountScreens.ChangePassword(onClose) },
                totpEnrol = { onClose -> accountScreens.TotpEnrol(onClose) },
                finishSecondFactor = finishSecondFactor,
                avatarInitial = { avatarInitialOf(yourName.saved, profiles.current()) },
                verifyEmail = {
                    VerifyEmailGateRoute(createAccountModel) { onSignedOut ->
                        VerifyEmailRoute(verifyEmailModel, onSignedOut = onSignedOut)
                    }
                },
                enterName = { NameStepRoute(nameStepModel) },
                signIn = { SignInContent() },
            )
        }
    }

    /**
     * The home tells of the deletes that ended after their list was left (LIST-04.3), and of the changes of sharing
     * that failed (M2-335.1.1), but not of one that it shows as made, once it has read its lists.
     */
    @Composable
    private fun TellOfWhatEndedAway() {
        val ended by deleteListModel.endedAway.collectAsStateWithLifecycle()
        SideEffect(ended) {
            ended.filter(deleteListModel::takeAway).forEach(openListModel.elsewhere::deleteEnded)
        }
        val failed by shareListModel.failedAway.collectAsStateWithLifecycle()
        val lists by listsModel.uiState.collectAsStateWithLifecycle()
        SideEffect(failed, lists) {
            if (failed.isNotEmpty() && !lists.areRead()) return@SideEffect
            val (made, missing) = failed.partition { it.wasMade(lists.sharingOf(it.listId)) }
            made.forEach(shareListModel::told)
            openListModel.elsewhere.sharingFailed(missing, shareListModel::told)
        }
    }

    /** The open list with the screens it opens over itself: rename, delete and share (M2-30, M2-34). */
    @Composable
    private fun OpenListContent(
        id: String,
        onBack: () -> Unit,
        onShowLists: () -> Unit,
        banner: BannerState,
    ) {
        val snackbar = remember { SnackbarHostState() }
        val renaming = renameListModel.uiState.collectAsStateWithLifecycle().value != null
        val deleting = deleteListModel.uiState.collectAsStateWithLifecycle().value != null
        val sharing =
            shareListModel.uiState
                .collectAsStateWithLifecycle()
                .value.ask != null
        val changes by shareListModel.changing.collectAsStateWithLifecycle()
        val elsewhere = openListModel.elsewhere
        val lists = listsModel.uiState.collectAsStateWithLifecycle()
        val listName by remember(id) { derivedStateOf { lists.value.nameOf(id) } }
        OpenListRoute(
            openListModel,
            id,
            itemSheetModel,
            onBack = onBack,
            onRename = { renameListModel.open(id, it) },
            onDelete = { name, count -> deleteListModel.open(id, name, count) },
            banner = banner,
            waitAnnouncement = offlineBannerModel.waitAnnouncement,
            // the open animation: the rows keep their order until it has finished (M2-92, #956)
            transitionRunning = isTransitioning(),
            onShare =
                { kind: ShareKind, household: String -> shareListModel.open(id, kind, household) }
                    .takeIf { id !in changes.onTheirWay },
            snackbar = snackbar,
            covered = renaming || deleting || sharing,
            onShowLists = onShowLists,
            listName = listName,
            sharingFailed = { now, over -> SharingFailedMessage(shareListModel, id, now, over, snackbar) },
        )
        RenameListRoute(renameListModel, id)
        val onSending = { sent: Boolean -> if (sent) elsewhere.deletedHere(id, open = true) else elsewhere.opened(id) }
        DeleteListRoute(deleteListModel, id, snackbar, openListModel::showsShared, onSending) {
            deletedHere(id)
            onBack()
        }
        ShareListRoute(shareListModel, id, snackbar, isLeaving())
    }

    /** The user deleted the list [id] on its own screen: its loss is not told of, and the kept rows drop it. */
    private fun deletedHere(id: String) {
        openListModel.elsewhere.deletedHere(id)
        listsModel.deletedHere(id)
    }

    @Composable
    private fun SignInContent() {
        val created by createAccountModel.uiState.collectAsStateWithLifecycle()
        val emailSignIn by emailSignInModel.uiState.collectAsStateWithLifecycle()
        // Built with the flow, not with their screens: text a process death kept is emptied by the next sign-in or
        // sign-out only if its view model exists then (#866).
        remember { listOf(resetPasswordModel, renameListModel) }
        val googleSignIn by signInModel.uiState.collectAsStateWithLifecycle()
        OnSignInLeft {
            signInModel.screenLeft()
            emailSignInModel.screenLeft()
            createAccountModel.screenLeft()
            resetPasswordModel.screenLeft()
        }
        SignInFlow(
            carryEmail = { toReset ->
                if (toReset) {
                    resetPasswordModel.carried(emailSignInModel.uiState.value.email)
                } else {
                    emailSignInModel.carried(resetPasswordModel.uiState.value.email)
                }
            },
            signIn = { onEmail -> SignInRoute(signInModel, onEmail) },
            emailSignIn = { onBack, onCreate, onForgot ->
                EmailSignInRoute(
                    emailSignInModel,
                    EmailSignInActions(onBack, onForgotPassword = onForgot, onCreateAccount = onCreate),
                )
            },
            createAccount = { onBack -> CreateAccountRoute(createAccountModel, onBack) },
            resetPassword = { onBack -> ResetPasswordRoute(resetPasswordModel, onBack) },
            secondFactorNeeded =
                emailSignIn.secondFactorNeeded || googleSignIn.secondFactorNeeded || created.secondFactorNeeded,
            spendSecondFactor = {
                // A new code step drops what an earlier one left, as on the account screens.
                secondFactorModel.reset()
                emailSignInModel.secondFactorShown()
                signInModel.secondFactorShown()
                createAccountModel.secondFactorShown()
            },
            secondFactorEnded = { byEmail ->
                if (byEmail) emailSignInModel.codeStepEnded() else signInModel.codeStepEnded()
            },
            secondFactor = { onBack, onStartAgain ->
                // Done: the session turns signed in and the start gates replace this flow.
                SecondFactorRoute(secondFactorModel, onBack = onBack, onDone = {}, onStartAgain = onStartAgain)
            },
            checkYourEmail = created.checkYourEmail,
            verifyEmail = {
                VerifyEmailRoute(
                    verifyEmailModel,
                    email = created.checkedEmail,
                    onSignedOut = createAccountModel::checkYourEmailShown,
                )
            },
        )
    }
}

/**
 * Calls [left] when the app leaves the sign-in step (M2-367); a recreated activity (a rotation) has not left it. One
 * recreated while the step animates away, or after the gates passed in the background, calls nothing: the forms then
 * empty when the session ends.
 */
@Composable
private fun OnSignInLeft(left: () -> Unit) {
    val changingConfigurations = rememberConfigurationChange()
    val currentLeft by rememberUpdatedState(left)
    DisposableEffect(Unit) {
        onDispose { if (!changingConfigurations()) currentLeft() }
    }
}

internal const val PENDING_INVITE_LINK = "pendingInviteLink"
internal const val TOTP_KEY_GIVEN_TO = "totpKeyGivenTo"
