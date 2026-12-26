package dk.bjarkebjarke.tally.household

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.rememberOneLineField
import dk.bjarkebjarke.tally.submitOnDone

const val CREATE_HOUSEHOLD_BUTTON_TAG = "create_household_button"
const val INVITE_BUTTON_TAG = "invite_button"
const val RETRY_INVITES_BUTTON_TAG = "retry_invites_button"
const val CONFIRM_MANAGE_BUTTON_TAG = "confirm_manage_button"
const val LEAVE_HOUSEHOLD_BUTTON_TAG = "leave_household_button"
const val DELETE_HOUSEHOLD_BUTTON_TAG = "delete_household_button"
const val MEMBER_MENU_TAG_PREFIX = "member_menu_"

/** What the remove and make owner controls do (HH-04, HH-06): ask, then confirm or cancel. */
data class ManageActions(
    val onAsk: (ManageConfirm) -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
)

/** What the household screen's controls do. */
data class HouseholdActions(
    val onBack: () -> Unit,
    val onName: (String) -> Unit,
    val onCreate: () -> Unit,
    val onInvite: () -> Unit,
    val onRevoke: (String) -> Unit,
    val onShare: (String) -> Unit,
    val onRetryInvites: () -> Unit,
    val manage: ManageActions,
    /** The snackbar with [HouseholdUiState.message] is gone. */
    val onMessageShown: () -> Unit,
)

/** Wireframe 14 (no household yet, HH-01) or wireframe 15 (members, invites, HH-02 and HH-04). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen(
    state: HouseholdUiState,
    actions: HouseholdActions,
    modifier: Modifier = Modifier,
) {
    state.shareCode?.let { code -> SideEffect(code) { actions.onShare(code) } }
    // In a household the page can be longer than the phone, so a message is a snackbar; the create form has its own.
    val snackbar = remember { SnackbarHostState() }
    val said = state.message?.takeIf { state.householdId != null }
    MessageSnackbar(
        snackbar,
        said?.let {
            messageText(it, state.inviteLimitResetsAt)
        },
        actions.onMessageShown,
        state.attempt,
    )
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.household_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.account_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(horizontal = Sizes.screenGutter)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            when {
                !state.loaded -> {}

                state.householdId == null -> {
                    CreateForm(state, actions)
                }

                else -> {
                    Members(state, actions)
                    state.confirm?.let {
                        ConfirmDialog(
                            it,
                            (state.household as? HouseholdState.Live)?.name.orEmpty(),
                            actions.manage,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateForm(
    state: HouseholdUiState,
    actions: HouseholdActions,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(Modifier.size(EmptyStateBubble), CircleShape, MaterialTheme.colorScheme.secondaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_home), null, Modifier.size(EmptyStateIcon))
            }
        }
        Text(
            stringResource(R.string.household_none_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.household_none_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        val nameError = state.nameError?.let { stringResource(it.text()) }
        val field = rememberOneLineField(state.newName, actions.onName)
        OutlinedTextField(
            field.value,
            field.onValueChange,
            // TalkBack reads this error in place of Material's general "Invalid input".
            Modifier.fillMaxWidth().semantics { if (nameError != null) error(nameError) },
            label = { Text(stringResource(R.string.household_name_label)) },
            isError = nameError != null,
            supportingText = nameError?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
            keyboardActions =
                submitOnDone(!state.busy, actions.onCreate),
        )
        Button(
            actions.onCreate,
            Modifier.fillMaxWidth().testTag(CREATE_HOUSEHOLD_BUTTON_TAG),
            enabled = !state.busy,
        ) { Text(stringResource(R.string.household_create)) }
        state.message?.let { Message(it, state.inviteLimitResetsAt) }
        HorizontalDivider(Modifier.padding(vertical = Spacing.s))
        Text(
            stringResource(R.string.household_join_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.household_join_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Members(
    state: HouseholdUiState,
    actions: HouseholdActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        when (val household = state.household) {
            null -> {}

            HouseholdState.Gone -> {
                Text(stringResource(R.string.household_gone), Modifier.padding(top = Spacing.xl))
            }

            HouseholdState.Failed -> {
                Text(stringResource(R.string.household_failed), Modifier.padding(top = Spacing.xl))
            }

            is HouseholdState.Live -> {
                MemberList(household, state, actions.manage)
                Invites(state, actions)
                LeaveOrDelete(household.ownerUid == state.myUid, !state.busy, actions.manage)
            }
        }
    }
}

@Composable
private fun MemberList(
    household: HouseholdState.Live,
    state: HouseholdUiState,
    manage: ManageActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(
            household.name,
            Modifier.padding(top = Spacing.l).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            pluralStringResource(R.plurals.household_member_count, state.members.size, state.members.size),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.members.forEach { member ->
            val isOwner = member.uid == household.ownerUid
            Row(
                Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (member.uid == state.myUid) {
                            stringResource(R.string.household_member_you, member.displayName)
                        } else {
                            member.displayName
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        stringResource(if (isOwner) R.string.household_role_owner else R.string.household_role_member),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (household.ownerUid == state.myUid && !isOwner) MemberMenu(member, manage, !state.busy)
            }
        }
    }
}

/** The owner's menu on another member (wireframe 15): Make owner (wireframe 36) and Remove (wireframe 35). */
@Composable
private fun MemberMenu(
    member: HouseholdMember,
    manage: ManageActions,
    enabled: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, Modifier.testTag(MEMBER_MENU_TAG_PREFIX + member.uid), enabled = enabled) {
            Icon(
                painterResource(R.drawable.ic_more_vert),
                stringResource(R.string.household_member_menu, member.displayName),
            )
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                { Text(stringResource(R.string.household_menu_make_owner)) },
                {
                    open = false
                    manage.onAsk(ManageConfirm.MakeOwner(member.uid, member.displayName))
                },
            )
            DropdownMenuItem(
                { Text(stringResource(R.string.household_menu_remove)) },
                {
                    open = false
                    manage.onAsk(ManageConfirm.Remove(member.uid, member.displayName))
                },
                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error),
            )
        }
    }
}

@Composable
private fun Invites(
    state: HouseholdUiState,
    actions: HouseholdActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        if (state.invitesFailed) {
            Text(
                stringResource(R.string.household_invites_failed),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(actions.onRetryInvites, Modifier.fillMaxWidth().testTag(RETRY_INVITES_BUTTON_TAG)) {
                Text(stringResource(R.string.household_retry))
            }
        }
        if (state.invites.isNotEmpty()) {
            Text(
                stringResource(R.string.household_invites_title),
                Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        state.invites.forEachIndexed { index, invite ->
            InviteItem(invite, revokeDescription(invite.daysLeft, index + 1, state.invites.size), actions.onRevoke)
        }
        Button(
            actions.onInvite,
            Modifier.fillMaxWidth().testTag(INVITE_BUTTON_TAG),
            enabled = !state.busy,
        ) {
            Icon(painterResource(R.drawable.ic_share), null, Modifier.padding(end = Spacing.s))
            Text(stringResource(R.string.household_invite))
        }
    }
}

/** One open invite; when the label and the revoke button do not fit side by side the button wraps under the label. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InviteItem(
    invite: InviteRow,
    revokeDescription: String,
    onRevoke: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_link), null, Modifier.padding(end = Spacing.l))
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(stringResource(R.string.household_invite_link), style = MaterialTheme.typography.bodyLarge)
                Text(
                    pluralStringResource(R.plurals.household_invite_expires, invite.daysLeft, invite.daysLeft),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            TextButton(
                { onRevoke(invite.code) },
                Modifier.semantics { contentDescription = revokeDescription },
            ) { Text(stringResource(R.string.household_revoke)) }
        }
    }
}

/** What TalkBack reads on the Revoke button of the invite at [number] of [count] open ones. */
@Composable
@ReadOnlyComposable
private fun revokeDescription(
    daysLeft: Int,
    number: Int,
    count: Int,
): String =
    if (count == 1) {
        pluralStringResource(R.plurals.household_revoke_description, daysLeft, daysLeft)
    } else {
        pluralStringResource(R.plurals.household_revoke_description_numbered, daysLeft, daysLeft, number, count)
    }

private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.household_name_empty
        NameError.TooLong -> R.string.household_name_long
    }

private class HouseholdStates : PreviewParameterProvider<HouseholdUiState> {
    override val values =
        sequenceOf(
            HouseholdUiState(loaded = true),
            HouseholdUiState(
                loaded = true,
                myUid = "a",
                householdId = "h",
                household = HouseholdState.Live("Nordvej 12", "a"),
                members = listOf(HouseholdMember("a", "Anna"), HouseholdMember("b", "Bo")),
                invites = listOf(InviteRow("code", 3)),
            ),
        )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun HouseholdScreenPreview(
    @PreviewParameter(HouseholdStates::class) state: HouseholdUiState,
) {
    TallyTheme {
        HouseholdScreen(state, HouseholdActions({}, {}, {}, {}, {}, {}, {}, ManageActions({}, {}, {}), {}))
    }
}
