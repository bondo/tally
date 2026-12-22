package dk.bjarkebjarke.tally

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction

/**
 * The keyboard's Done key does what the form's main button does (M2-118, review U-06): it hides the keyboard, so the
 * answer is not covered, and while the button is [enabled] calls [submit].
 */
internal fun submitOnDone(
    enabled: Boolean,
    submit: () -> Unit,
) = KeyboardActions(
    onDone = {
        defaultKeyboardAction(ImeAction.Done)
        if (enabled) {
            submit()
        }
    },
)
