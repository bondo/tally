package dk.bjarkebjarke.tally.household

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState

const val CREATE_HOUSEHOLD_BUTTON_TAG = "create_household_button"
const val INVITE_BUTTON_TAG = "invite_button"
const val RETRY_INVITES_BUTTON_TAG = "retry_invites_button"
const val LEAVE_HOUSEHOLD_BUTTON_TAG = "leave_household_button"
const val DELETE_HOUSEHOLD_BUTTON_TAG = "delete_household_button"
const val CONFIRM_MANAGE_BUTTON_TAG = "confirm_manage_button"
const val MEMBER_MENU_TAG_PREFIX = "member_menu_"

/** What the leave, remove, transfer and delete controls do (HH-05, HH-06): ask, then confirm or cancel. */
data class ManageActions(
    val onAsk: (ManageConfirm) -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onCancel: () -> Unit = {},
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
    val manage: ManageActions = ManageActions(),
)

/** Wireframe 14 (no household yet, HH-01) or wireframe 15 (members, invites, HH-02 and HH-04). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen(
    state: HouseholdUiState,
    actions: HouseholdActions,
    modifier: Modifier = Modifier,
) {
    state.shareCode?.let { code -> LaunchedEffect(code) { actions.onShare(code) } }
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
                    state.message?.let { Message(it) }
                    state.confirm?.let { ConfirmDialog(it, state, actions.manage) }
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
        OutlinedTextField(
            state.newName,
            actions.onName,
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.household_name_label)) },
            isError = state.nameError != null,
            supportingText = state.nameError?.let { { Text(stringResource(it.text())) } },
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
        )
        Button(
            actions.onCreate,
            Modifier.fillMaxWidth().testTag(CREATE_HOUSEHOLD_BUTTON_TAG),
            enabled = !state.busy,
        ) { Text(stringResource(R.string.household_create)) }
        state.message?.let { Message(it) }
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
                if (household.ownerUid == state.myUid) {
                    OutlinedButton(
                        { actions.manage.onAsk(ManageConfirm.Delete) },
                        Modifier.fillMaxWidth().testTag(DELETE_HOUSEHOLD_BUTTON_TAG),
                        enabled = !state.busy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.household_delete)) }
                } else {
                    OutlinedButton(
                        { actions.manage.onAsk(ManageConfirm.Leave) },
                        Modifier.fillMaxWidth().testTag(LEAVE_HOUSEHOLD_BUTTON_TAG),
                        enabled = !state.busy,
                    ) { Text(stringResource(R.string.household_leave)) }
                }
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
                { Text(stringResource(R.string.household_make_owner)) },
                {
                    open = false
                    manage.onAsk(ManageConfirm.MakeOwner(member.uid, member.displayName))
                },
            )
            DropdownMenuItem(
                { Text(stringResource(R.string.household_remove)) },
                {
                    open = false
                    manage.onAsk(ManageConfirm.Remove(member.uid, member.displayName))
                },
            )
        }
    }
}

/** Wireframes 35 to 37 and the leave dialog; the household name is the live doc's. */
@Composable
private fun ConfirmDialog(
    confirm: ManageConfirm,
    state: HouseholdUiState,
    manage: ManageActions,
) {
    val household = (state.household as? HouseholdState.Live)?.name.orEmpty()
    val title: String
    val body: String
    val action: Int
    when (confirm) {
        ManageConfirm.Leave -> {
            title = stringResource(R.string.household_leave_title)
            body = stringResource(R.string.household_leave_body, household)
            action = R.string.household_leave_action
        }

        ManageConfirm.Delete -> {
            title = stringResource(R.string.household_delete_title)
            body = stringResource(R.string.household_delete_body, household)
            action = R.string.household_delete_action
        }

        is ManageConfirm.Remove -> {
            title = stringResource(R.string.household_remove_title, confirm.name)
            body = stringResource(R.string.household_remove_body, confirm.name)
            action = R.string.household_remove
        }

        is ManageConfirm.MakeOwner -> {
            title = stringResource(R.string.household_owner_title, confirm.name)
            body = stringResource(R.string.household_owner_body, confirm.name)
            action = R.string.household_make_owner
        }
    }
    AlertDialog(
        onDismissRequest = manage.onCancel,
        title = { Text(title) },
        text = { Text(body) },
        dismissButton = { TextButton(manage.onCancel) { Text(stringResource(R.string.household_cancel)) } },
        confirmButton = {
            val danger = confirm !is ManageConfirm.MakeOwner
            TextButton(
                manage.onConfirm,
                Modifier.testTag(CONFIRM_MANAGE_BUTTON_TAG),
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor =
                            if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    ),
            ) { Text(stringResource(action)) }
        },
    )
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
        state.invites.forEach { invite ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_link), null, Modifier.padding(end = Spacing.l))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.household_invite_link), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        pluralStringResource(R.plurals.household_invite_expires, invite.daysLeft, invite.daysLeft),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                TextButton({ actions.onRevoke(invite.code) }) { Text(stringResource(R.string.household_revoke)) }
            }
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

@Composable
private fun Message(message: HouseholdMessage) {
    Text(
        stringResource(message.text()),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

private fun HouseholdMessage.text(): Int =
    when (this) {
        HouseholdMessage.NeedsConnection -> R.string.needs_connection
        HouseholdMessage.CreateFailed -> R.string.household_create_failed
        HouseholdMessage.AlreadyInHousehold -> R.string.household_already
        HouseholdMessage.InviteFailed -> R.string.household_invite_failed
        HouseholdMessage.RevokeFailed -> R.string.household_revoke_failed
        HouseholdMessage.TransferFirst -> R.string.household_transfer_first
        HouseholdMessage.ManageFailed -> R.string.household_manage_failed
    }

private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.household_name_empty
        NameError.TooLong -> R.string.household_name_long
    }
