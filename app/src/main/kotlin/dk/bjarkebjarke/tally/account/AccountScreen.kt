package dk.bjarkebjarke.tally.account

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.BuildConfig
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile

const val ACCOUNT_TAG = "account"
const val SIGN_OUT_QUESTION_TAG = "sign_out_question_dialog"

/** The Account screen: [viewModel]'s state on the stateless [AccountScreen]. */
@Composable
fun AccountRoute(
    viewModel: AccountViewModel,
    yourName: YourNameViewModel,
    deleteAccount: DeleteAccountViewModel,
    export: ExportViewModel,
    onBack: () -> Unit,
    onChangePassword: () -> Unit,
    onTurnOnTwoStep: () -> Unit,
    onGoToHousehold: () -> Unit,
    onTurnOffTwoStep: () -> Unit,
    modifier: Modifier = Modifier,
    twoStepOn: Boolean = false,
    household: HouseholdRow = HouseholdRow.Unread,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val name by yourName.uiState.collectAsStateWithLifecycle()
    // The view model outlives a sign-out in this activity: read the account again at every opening (the host keeps
    // one view model for the route, so no key but the opening is needed).
    SideEffect(Unit) { viewModel.opened() }
    val actions =
        AccountActions(
            onBack,
            viewModel::signOut,
            viewModel::signOutAnyway,
            viewModel::cancelSignOut,
            viewModel::failureShown,
            viewModel::setCrashReports,
            onChangePassword,
            viewModel::passwordChangedShown,
            deleteAccount::start,
            onTurnOnTwoStep,
            onTurnOffTwoStep,
            viewModel::twoStepMessageShown,
            onGoToHousehold,
        )
    val nameActions = YourNameActions(yourName::edit, yourName::nameChanged, yourName::save, yourName::cancel)
    val deleting by deleteAccount.uiState.collectAsStateWithLifecycle()
    val deleteActions = deleteActionsOf(deleteAccount, onGoToHousehold)
    val exporting by export.uiState.collectAsStateWithLifecycle()
    val exportActions = ExportActions(export::start, export::cancel, export::choose, export::messageShown)
    val context = LocalContext.current
    // The picker is asked only once the lists are read; its answer writes the file or, cancelled, nothing.
    val file = exporting.ready
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(file?.mimeType ?: JSON_MIME)) { uri ->
            export.picked(uri?.let { { openForExport(context.contentResolver, it) } })
        }
    SideEffect(file) {
        if (file != null) {
            // The file moves out of "ready" first, so a new composition (the activity recreated) cannot open it again.
            export.pickerOpened()
            try {
                picker.launch(file.name)
            } catch (_: ActivityNotFoundException) {
                export.pickerFailed() // a profile without a files app
            }
        }
    }
    AccountScreen(
        state,
        actions,
        name,
        nameActions,
        deleteActions,
        exportActions,
        modifier,
        deleting,
        exporting,
        twoStepOn,
        household = household,
    )
}

private const val JSON_MIME = "application/json"

/**
 * Wireframe 18: who is signed in; "Your name" (wireframe 43, M1-39.4), for a password account "Change password"
 * (M1-22.3) and the two-step row, the [household] row (M2-181.1), the export, the crash-report switch and the
 * privacy link (privacy Q10); then
 * "Sign out" and "Delete account" (AUTH-04, M1-32.6; its dialogs are [DeleteAccountDialogs] of [deleting]); last the
 * [version] line (M2-181). The sign-out question is wireframe 39 or 45, or that of an unfinished deletion (M2-133);
 * a failed sign-out and "Password changed" are snackbars, reported shown at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    state: AccountUiState,
    actions: AccountActions,
    name: YourNameUiState,
    nameActions: YourNameActions,
    deleteActions: DeleteAccountActions,
    exportActions: ExportActions,
    modifier: Modifier = Modifier,
    deleting: DeleteAccountUiState = DeleteAccountUiState(),
    exporting: ExportUiState = ExportUiState(),
    twoStepOn: Boolean = false,
    version: String = BuildConfig.VERSION_NAME,
    household: HouseholdRow = HouseholdRow.Unread,
) {
    val snackbar = remember { SnackbarHostState() }
    AccountSnackbars(snackbar, state, actions, exporting, exportActions)
    val uriHandler = LocalUriHandler.current
    val privacyUrl = stringResource(R.string.account_privacy_url)
    Scaffold(
        modifier.testTag(ACCOUNT_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.account_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.account_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // At a large font size the rows do not fit on a small phone, so they scroll; else the version line sits at
        // the bottom (wireframe 18).
        BoxWithConstraints(Modifier.padding(padding)) {
            Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight)) {
                // The saved name (AUTH-12) once it is read, else the sign-in's, so a rename shows here too.
                ProfileHeader(state.profile.copy(name = name.saved ?: state.profile.name))
                GroupDivider()
                SettingsRows(state, actions, name.saved, nameActions.onEdit, twoStepOn)
                HouseholdEntry(household, actions.onHousehold)
                ActionRow(
                    R.string.account_export,
                    RowIcons(R.drawable.ic_download),
                    stringResource(R.string.account_export_body),
                    enabled = !exporting.working,
                    onClick = exportActions.onStart,
                )
                CrashReportsRow(state.sendCrashReports, actions.onCrashReports)
                ActionRow(R.string.account_privacy, icons = RowIcons(R.drawable.ic_shield)) {
                    openLink(uriHandler::openUri, privacyUrl)
                }
                GroupDivider()
                ActionRow(
                    R.string.account_sign_out,
                    RowIcons(R.drawable.ic_logout),
                    stringResource(R.string.account_sign_out_body),
                    enabled = !state.signingOut,
                    onClick = actions.onSignOut,
                )
                ActionRow(
                    R.string.account_delete,
                    icons = RowIcons(R.drawable.ic_delete_forever),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = actions.onDeleteAccount,
                )
                Spacer(Modifier.weight(1f))
                VersionLine(version)
            }
        }
    }
    state.question?.let { SignOutQuestionDialog(it, actions) }
    name.editing?.let { YourNameDialog(it, nameActions) }
    DeleteAccountDialogs(deleting, deleteActions)
    ExportDialog(exporting, exportActions)
}

/** No browser (or a restricted profile) makes the handler throw; the screen stays as it is. */
private fun openLink(
    open: (String) -> Unit,
    url: String,
) {
    try {
        open(url)
    } catch (_: IllegalArgumentException) {
        // Nothing can open the link.
    }
}

/** The settings above the second divider that are about the user: name, password and two-step. */
@Composable
private fun SettingsRows(
    state: AccountUiState,
    actions: AccountActions,
    savedName: String?,
    onEditName: () -> Unit,
    twoStepOn: Boolean,
) {
    YourNameRow(savedName, onEditName)
    if (state.profile.hasPassword) {
        ActionRow(
            R.string.account_change_password,
            icons = RowIcons(R.drawable.ic_password, R.drawable.ic_chevron_right),
            onClick = actions.onChangePassword,
        )
        // AUTH-09.5: only a password account is offered two-step verification (M2-49.5.5). Turning it off asks in
        // a dialog, so only "Turn on", which opens a screen, has the chevron.
        ActionRow(
            if (twoStepOn) R.string.account_two_step_turn_off else R.string.account_two_step_turn_on,
            icons = RowIcons(R.drawable.ic_phonelink_lock, R.drawable.ic_chevron_right.takeUnless { twoStepOn }),
            onClick = actions.twoStepClick(twoStepOn),
        )
    }
}

/** Wireframe 18's Household row, which opens the household screen also when there is no household yet. */
@Composable
private fun HouseholdEntry(
    household: HouseholdRow,
    onClick: () -> Unit,
) = ActionRow(
    R.string.account_household,
    RowIcons(R.drawable.ic_home_outlined, R.drawable.ic_chevron_right),
    when (household) {
        HouseholdRow.Unread -> null
        HouseholdRow.None -> stringResource(R.string.account_household_none)
        is HouseholdRow.Named -> household.name
    },
    onClick = onClick,
)

/** Wireframe 18's line between the groups, with its `.divider` gap above and below. */
@Composable
private fun GroupDivider() = HorizontalDivider(Modifier.padding(vertical = Spacing.s))

@Composable
private fun ProfileHeader(profile: AccountProfile) {
    Row(
        Modifier.fillMaxWidth().padding(Sizes.screenGutter),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Surface(Modifier.size(Sizes.minTouchTarget), CircleShape, MaterialTheme.colorScheme.primaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Text(initialOf(profile), style = MaterialTheme.typography.titleMedium)
            }
        }
        Column {
            profile.name?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            profile.email?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** The first letter of the name, else of the email; empty when the sign-in gave neither. */
fun initialOf(profile: AccountProfile): String =
    (profile.name ?: profile.email)?.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty()

/**
 * The home avatar's letter (AUTH-12, M1-195): the first letter of the [saved] name once it is read, so it follows a
 * rename (wireframe 43); until then, or when the saved name has no letter, [initialOf] the sign-in's profile.
 */
fun avatarInitialOf(
    saved: String?,
    profile: AccountProfile,
): String = saved?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: initialOf(profile)

/**
 * The "Sign out?" question. That of an unfinished account deletion (M2-133) also offers to finish it, which goes to
 * "Delete account": the question closes and the deletion starts as from its row.
 */
@Composable
private fun SignOutQuestionDialog(
    question: SignOutQuestion,
    actions: AccountActions,
) {
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(SIGN_OUT_QUESTION_TAG),
        title = { Text(stringResource(R.string.sign_out_question_title)) },
        text = {
            val text =
                when (question) {
                    SignOutQuestion.NotSentYet -> R.string.sign_out_not_sent
                    SignOutQuestion.MayNotBeSent -> R.string.sign_out_may_not_be_sent
                    SignOutQuestion.DeletionUnfinished -> R.string.sign_out_deletion_unfinished
                }
            // At a large font size the text does not fit the dialog above its three buttons, so it scrolls.
            Text(stringResource(text), Modifier.verticalScroll(rememberScrollState()))
        },
        dismissButton = { TextButton(actions.onCancel) { Text(stringResource(R.string.sign_out_cancel)) } },
        // Both buttons go straight into the dialog's button flow, which wraps them when they do not fit one line.
        // The flow leads with the first of them (rightmost, or topmost when wrapped): finishing the deletion.
        confirmButton = {
            if (question == SignOutQuestion.DeletionUnfinished) {
                TextButton({
                    actions.onCancel()
                    actions.onDeleteAccount()
                }) { Text(stringResource(R.string.sign_out_finish_deletion)) }
            }
            TextButton(actions.onSignOutAnyway) {
                Text(stringResource(R.string.sign_out_anyway), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun AccountScreenPreview() {
    TallyTheme {
        AccountScreen(
            AccountUiState(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
            AccountActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            YourNameUiState("Sam Jensen"),
            YourNameActions({}, {}, {}, {}),
            DeleteAccountActions({}, {}, {}, {}, {}, {}),
            ExportActions({}, {}, {}, {}),
        )
    }
}
