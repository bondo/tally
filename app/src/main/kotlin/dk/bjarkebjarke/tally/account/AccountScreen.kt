package dk.bjarkebjarke.tally.account

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    )
}

private const val JSON_MIME = "application/json"

/**
 * Wireframe 18: who is signed in, "Your name" (wireframe 43, M1-39.4), "Change password" for a password account
 * (M1-22.3), "Sign out", the privacy link (privacy Q10) and "Delete account" (AUTH-04, M1-32.6; its dialogs are
 * [DeleteAccountDialogs] of [deleting]). M1-19 and M1-23 add their rows. The sign-out question is wireframe 39 or 45,
 * or that of an unfinished deletion (M2-133);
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
    householdName: String? = null,
    version: String = "",
) {
    check(householdName != version) // stub: M2-181's screen is not built yet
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
        // At a large font size the rows do not fit on a small phone, so they scroll.
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            // The saved name (AUTH-12) once it is read, else the sign-in's, so a rename shows here too.
            ProfileHeader(state.profile.copy(name = name.saved ?: state.profile.name))
            HorizontalDivider()
            YourNameRow(name.saved, nameActions.onEdit)
            if (state.profile.hasPassword) {
                ActionRow(
                    R.string.account_change_password,
                    null,
                    onClick = actions.onChangePassword,
                )
                // AUTH-09.5: only a password account is offered two-step verification (M2-49.5.5).
                val title = if (twoStepOn) R.string.account_two_step_turn_off else R.string.account_two_step_turn_on
                ActionRow(title, null, onClick = actions.twoStepClick(twoStepOn))
            }
            ActionRow(
                R.string.account_sign_out,
                R.string.account_sign_out_body,
                !state.signingOut,
                onClick = actions.onSignOut,
            )
            ActionRow(
                R.string.account_export,
                R.string.account_export_body,
                !exporting.working,
                onClick = exportActions.onStart,
            )
            CrashReportsRow(state.sendCrashReports, actions.onCrashReports)
            ActionRow(R.string.account_privacy, null) { openLink(uriHandler::openUri, privacyUrl) }
            ActionRow(
                R.string.account_delete,
                null,
                titleColor = MaterialTheme.colorScheme.error,
                onClick = actions.onDeleteAccount,
            )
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

/** Privacy Q3: the whole row is the switch; it is off until the user turns it on. */
@Composable
private fun CrashReportsRow(
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(on, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = Sizes.listRowMin)
            .padding(horizontal = Sizes.screenGutter, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        RowText(R.string.account_crash_title, R.string.account_crash_body, Modifier.weight(1f))
        Switch(on, null)
    }
}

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

/** A touchable row of Account: [title] over an optional [body]. */
@Composable
private fun ActionRow(
    title: Int,
    body: Int?,
    enabled: Boolean = true,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) = RowText(
    title,
    body,
    Modifier
        .fillMaxWidth()
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = Sizes.listRowMin)
        .padding(horizontal = Sizes.screenGutter, vertical = Spacing.s),
    titleColor,
)

@Composable
private fun RowText(
    title: Int,
    body: Int?,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Text(
            stringResource(title),
            color = titleColor,
            style = MaterialTheme.typography.bodyLarge,
        )
        body?.let {
            Text(stringResource(it), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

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
        confirmButton = {
            TextButton(actions.onSignOutAnyway) {
                Text(stringResource(R.string.sign_out_anyway), color = MaterialTheme.colorScheme.error)
            }
            if (question == SignOutQuestion.DeletionUnfinished) {
                TextButton({
                    actions.onCancel()
                    actions.onDeleteAccount()
                }) { Text(stringResource(R.string.sign_out_finish_deletion)) }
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
            AccountActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            YourNameUiState("Sam Jensen"),
            YourNameActions({}, {}, {}, {}),
            DeleteAccountActions({}, {}, {}, {}, {}, {}),
            ExportActions({}, {}, {}, {}),
        )
    }
}
