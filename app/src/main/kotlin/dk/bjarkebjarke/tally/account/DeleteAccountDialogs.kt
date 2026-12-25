package dk.bjarkebjarke.tally.account

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

const val DELETE_ACCOUNT_DIALOG_TAG = "delete_account_dialog"
const val DELETE_ACCOUNT_PASSWORD_TAG = "delete_account_password_dialog"
const val DELETE_ACCOUNT_TRANSFER_TAG = "delete_account_transfer_dialog"
const val DELETE_ACCOUNT_ERROR_TAG = "delete_account_error_dialog"
const val DELETE_ACCOUNT_MORE_ABOVE_TAG = "delete_account_more_above"
const val DELETE_ACCOUNT_MORE_BELOW_TAG = "delete_account_more_below"

/**
 * The Delete account dialog of [state] (AUTH-04): transfer first (wireframe 38), the confirm (wireframe 19), the
 * password prompt of the recent sign-in, or, with no step, the error of a check that did not answer. Every button waits
 * while a check or a run is going on.
 */
@Composable
fun DeleteAccountDialogs(
    state: DeleteAccountUiState,
    actions: DeleteAccountActions,
) {
    when (state.step) {
        DeleteAccountStep.None -> {
            if (state.error != null) ErrorDialog(state, actions)
        }

        DeleteAccountStep.TransferFirst -> {
            TransferFirstDialog(actions)
        }

        DeleteAccountStep.Confirm -> {
            DeleteAccountConfirmDialog(state, actions)
        }

        DeleteAccountStep.Password -> {
            PasswordDialog(state, actions)
        }
    }
}

@Composable
private fun TransferFirstDialog(actions: DeleteAccountActions) {
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(DELETE_ACCOUNT_TRANSFER_TAG),
        title = { Text(stringResource(R.string.delete_account_transfer_title)) },
        text = { DialogText { Text(stringResource(R.string.delete_account_transfer_body)) } },
        dismissButton = { TextButton(actions.onCancel) { Text(stringResource(R.string.delete_account_ok)) } },
        confirmButton = {
            TextButton(actions.onGoToHousehold) { Text(stringResource(R.string.delete_account_go_to_household)) }
        },
    )
}

@Composable
private fun ErrorDialog(
    state: DeleteAccountUiState,
    actions: DeleteAccountActions,
) {
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(DELETE_ACCOUNT_ERROR_TAG),
        title = { Text(stringResource(R.string.account_delete)) },
        text = {
            DialogText {
                // A retry keeps the error it follows, which would contradict the running line.
                if (state.running) DeleteAccountRunning() else Messages(state)
            }
        },
        confirmButton = {
            // The start's finish of a deletion (M1-32.8) cannot be dismissed: its button tries again.
            val label = if (state.required) R.string.delete_account_try_again else R.string.delete_account_ok
            TextButton(actions.onCancel, enabled = !state.busy) { Text(stringResource(label)) }
        },
    )
}

@Composable
private fun DeleteAccountConfirmDialog(
    state: DeleteAccountUiState,
    actions: DeleteAccountActions,
) {
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(DELETE_ACCOUNT_DIALOG_TAG),
        title = { Text(stringResource(R.string.delete_account_title)) },
        text = {
            DialogText {
                if (state.running) DeleteAccountRunning() else Text(stringResource(R.string.delete_account_body))
                Messages(state)
            }
        },
        dismissButton = if (state.required) null else ({ CancelButton(state, actions) }),
        confirmButton = { DeleteButton(state, actions.onConfirm) },
    )
}

@Composable
private fun PasswordDialog(
    state: DeleteAccountUiState,
    actions: DeleteAccountActions,
) {
    val wrong = if (state.passwordWrong) stringResource(R.string.change_password_wrong) else null
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(DELETE_ACCOUNT_PASSWORD_TAG),
        title = { Text(stringResource(R.string.delete_account_title)) },
        text = {
            DialogText {
                // The running line, or an error, takes the note's place at every font size: with both, a large one
                // hides the last line. It stays away while typing clears the error, so that the field does not move
                // under the user.
                if (state.running) {
                    DeleteAccountRunning()
                } else if (!state.hasFailed && state.error == null) {
                    Text(stringResource(R.string.delete_account_password_note))
                }
                // The label sits above the field: inside the narrow dialog it never finished measuring at a large font.
                val label = stringResource(R.string.change_password_current)
                Text(label, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    state.password,
                    actions.onPassword,
                    Modifier.fillMaxWidth().semantics {
                        contentDescription = label
                        wrong?.let { error(it) }
                    },
                    trailingIcon = {
                        IconButton(actions.onTogglePassword) {
                            val shown = state.passwordShown
                            val icon = if (shown) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                            val label =
                                if (shown) {
                                    R.string.change_password_hide_current
                                } else {
                                    R.string.change_password_show_current
                                }
                            Icon(painterResource(icon), stringResource(label))
                        }
                    },
                    supportingText = wrong?.let { { Text(it) } },
                    isError = wrong != null,
                    singleLine = true,
                    visualTransformation =
                        if (state.passwordShown) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (!state.busy) actions.onSubmit() }),
                )
                Messages(state)
            }
        },
        dismissButton = if (state.required) null else ({ CancelButton(state, actions) }),
        confirmButton = { DeleteButton(state, actions.onSubmit) },
    )
}

/**
 * The text of a dialog, which scrolls when a large font or a short screen leaves too little room. A divider marks each
 * side where text is cut off, so that the scroll is not a hidden one.
 */
@Composable
private fun DialogText(content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    // The dividers lie over the text, so that showing one never takes the room that the text needs.
    Box {
        Column(Modifier.verticalScroll(scroll), Arrangement.spacedBy(Spacing.s), content = content)
        if (scroll.canScrollBackward) {
            HorizontalDivider(Modifier.align(Alignment.TopCenter).testTag(DELETE_ACCOUNT_MORE_ABOVE_TAG))
        }
        // Before the first measure the scroll has no end (Int.MAX_VALUE), and nothing is known to be cut.
        if (scroll.canScrollForward && scroll.maxValue != Int.MAX_VALUE) {
            HorizontalDivider(Modifier.align(Alignment.BottomCenter).testTag(DELETE_ACCOUNT_MORE_BELOW_TAG))
        }
    }
}

@Composable
private fun CancelButton(
    state: DeleteAccountUiState,
    actions: DeleteAccountActions,
) = TextButton(actions.onCancel, enabled = !state.busy) { Text(stringResource(R.string.delete_account_cancel)) }

@Composable
private fun DeleteButton(
    state: DeleteAccountUiState,
    onClick: () -> Unit,
) = TextButton(onClick, enabled = !state.busy) {
    Text(stringResource(R.string.account_delete), color = MaterialTheme.colorScheme.error)
}

/** The error of the step, and that the deletion finishes at the next start when the marker is kept. */
@Composable
private fun Messages(state: DeleteAccountUiState) {
    Column(
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        state.error?.let { Text(stringResource(it.text()), color = MaterialTheme.colorScheme.error) }
        if (state.error != null && state.finishesAtNextStart) {
            Text(stringResource(R.string.delete_account_finishes_at_next_start))
        }
    }
}

private val DeleteAccountUiState.running get() = busy && deleting

@StringRes
private fun DeleteAccountError.text(): Int =
    when (this) {
        DeleteAccountError.NeedsConnection -> R.string.needs_connection
        DeleteAccountError.Failed -> R.string.delete_account_failed
        DeleteAccountError.WrongAccount -> R.string.delete_account_wrong_account
        DeleteAccountError.SignInAgain -> R.string.delete_account_sign_in_again
        DeleteAccountError.TooManyAttempts -> R.string.email_signin_too_many
        DeleteAccountError.SecondFactorExpired -> R.string.second_factor_expired_delete_account
    }

private class DeleteAccountStates : PreviewParameterProvider<DeleteAccountUiState> {
    override val values =
        sequenceOf(
            DeleteAccountUiState(DeleteAccountStep.Confirm),
            DeleteAccountUiState(DeleteAccountStep.Password, passwordWrong = true),
            DeleteAccountUiState(DeleteAccountStep.TransferFirst),
            DeleteAccountUiState(error = DeleteAccountError.NeedsConnection),
        )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun DeleteAccountDialogsPreview(
    @PreviewParameter(DeleteAccountStates::class) state: DeleteAccountUiState,
) {
    TallyTheme {
        DeleteAccountDialogs(state, DeleteAccountActions({}, {}, {}, {}, {}, {}))
    }
}
