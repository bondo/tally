package dk.bjarkebjarke.tally

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark

/**
 * A password field that fills the width. [value] is the password the view model holds, [onChange] gets the whole text
 * after each edit of the user's, and the field takes over a [value] that changes, as when the view model empties it.
 * Hidden, every character is masked, also the one just typed; [visible] shows the text.
 *
 * The field's text is remembered, never saved: no password goes into the instance state (so no
 * `rememberTextFieldState`).
 */
@Composable
internal fun PasswordTextField(
    value: String,
    onChange: (String) -> Unit,
    visible: Boolean,
    imeAction: ImeAction,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    onKeyboardAction: KeyboardActionHandler? = null,
) {
    val state = remember { TextFieldState(value) }
    SideEffect(value) {
        if (!state.text.contentEquals(value)) state.setTextAndPlaceCursorAtEnd(value)
    }
    val report by rememberUpdatedState(onChange)
    // Runs for the user's input only, so a value taken over above is not reported back. A moved cursor is input too.
    val reportEdits =
        remember {
            InputTransformation {
                if (!asCharSequence().contentEquals(originalText)) report(asCharSequence().toString())
            }
        }
    OutlinedSecureTextField(
        state,
        modifier.fillMaxWidth().onPreviewKeyEvent { it.isUndoOrRedo() },
        label = label?.let { { it() } },
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        inputTransformation = reportEdits,
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        onKeyboardAction = onKeyboardAction,
    )
}

/**
 * The chords a text field takes for undo and redo. A password field swallows them: they change its text without running
 * the InputTransformation, which would leave the view model with a password the field no longer shows.
 */
private fun KeyEvent.isUndoOrRedo() = isCtrlPressed && (key == Key.Z || key == Key.Y)

/** [submitOnDone] for a password field, which takes a [KeyboardActionHandler]. */
internal fun passwordSubmitOnDone(
    enabled: Boolean,
    submit: () -> Unit,
) = KeyboardActionHandler { performDefaultAction ->
    performDefaultAction()
    if (enabled) {
        submit()
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun PasswordTextFieldPreview() {
    TallyTheme {
        PasswordTextField(
            "secret",
            {},
            visible = false,
            imeAction = ImeAction.Done,
            label = { Text(stringResource(R.string.auth_password)) },
        )
    }
}
