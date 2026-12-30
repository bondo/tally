package dk.bjarkebjarke.tally.household

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Transfer

/** The write [what] asks for on [householdId] (HH-04 to HH-06); null when it ended as asked, else the message. */
internal suspend fun Households.manage(
    what: ManageConfirm,
    householdId: String,
): HouseholdMessage? =
    when (what) {
        ManageConfirm.Leave -> {
            when (leave(householdId)) {
                Leaving.Left -> null
                Leaving.Owner -> HouseholdMessage.TransferFirst
                Leaving.NoRoom -> HouseholdMessage.OutOfStorage
                else -> HouseholdMessage.ManageFailed
            }
        }

        ManageConfirm.Delete -> {
            ended(deleteHousehold(householdId), Deletion.Deleted, Deletion.NoRoom)
        }

        is ManageConfirm.Remove -> {
            ended(removeMember(householdId, what.uid), Removal.Removed, Removal.NoRoom)
        }

        is ManageConfirm.MakeOwner -> {
            ended(transferOwnership(householdId, what.uid), Transfer.Transferred, Transfer.NoRoom)
        }
    }

private fun <R> ended(
    result: R,
    asked: R,
    noRoom: R,
): HouseholdMessage? =
    when (result) {
        asked -> null
        noRoom -> HouseholdMessage.OutOfStorage
        else -> HouseholdMessage.ManageFailed
    }

/** The owner's Delete household (wireframe 37) or a member's Leave household (wireframe 34), under the invites. */
@Composable
internal fun LeaveOrDelete(
    isOwner: Boolean,
    enabled: Boolean,
    manage: ManageActions,
) {
    if (isOwner) {
        TextButton(
            { manage.onAsk(ManageConfirm.Delete) },
            Modifier.fillMaxWidth().testTag(DELETE_HOUSEHOLD_BUTTON_TAG),
            enabled = enabled,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.household_delete)) }
    } else {
        TextButton(
            { manage.onAsk(ManageConfirm.Leave) },
            Modifier.fillMaxWidth().testTag(LEAVE_HOUSEHOLD_BUTTON_TAG),
            enabled = enabled,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.household_leave)) }
    }
}

/** Wireframes 34 to 37: Cancel, or the action in the danger colour unless it makes an owner. */
@Composable
internal fun ConfirmDialog(
    confirm: ManageConfirm,
    household: String,
    manage: ManageActions,
) {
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
        // A long name would take all the height; the explanation below repeats it in full.
        title = { Text(title, maxLines = 5, overflow = TextOverflow.Ellipsis) },
        // At a large font size the explanation is taller than the dialog; the buttons stay below it.
        text = { Text(body, Modifier.verticalScroll(rememberScrollState())) },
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

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun LeaveOrDeletePreview() {
    TallyTheme {
        Surface {
            Column {
                LeaveOrDelete(isOwner = true, enabled = true, ManageActions({}, {}, {}))
                LeaveOrDelete(isOwner = false, enabled = true, ManageActions({}, {}, {}))
            }
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ConfirmDialogPreview() {
    TallyTheme {
        ConfirmDialog(ManageConfirm.Remove("b", "Bo"), "Nordvej 12", ManageActions({}, {}, {}))
    }
}
