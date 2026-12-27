package dk.bjarkebjarke.tally

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction

/**
 * The keyboard's Done key does what the form's main button does (M2-118, review U-06): it hides the keyboard, so the
 * answer is not covered, and while the button is [enabled] calls [submit]. New list does not use it: its type, chosen
 * below the name, cannot be changed later (M2-383).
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
