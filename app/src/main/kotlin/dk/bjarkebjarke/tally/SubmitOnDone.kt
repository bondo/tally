package dk.bjarkebjarke.tally

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.input.KeyboardActionHandler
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
