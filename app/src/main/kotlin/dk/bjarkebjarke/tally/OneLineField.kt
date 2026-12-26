package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dk.bjarkebjarke.tally.domain.Validation

/** What a name's text field shows, and what takes the field's edits. */
internal data class OneLineField(
    val value: TextFieldValue,
    val onValueChange: (TextFieldValue) -> Unit,
)

/**
 * The state of a field for the name of an item, a list, a household or a person (M2-337), showing [text]. A run of
 * line breaks that is typed or pasted becomes one space ([Validation.oneLine]) and [onText] hears the result. With
 * [cursorAtEnd] a text set from outside puts the cursor at its end, so the next key typed appends (ITEM-02).
 * A form that builds a name and another field in one place passes [isName] false for the other, which is left as typed.
 */
@Composable
internal fun rememberOneLineField(
    text: String,
    onText: (String) -> Unit,
    cursorAtEnd: Boolean = false,
    isName: Boolean = true,
): OneLineField {
    fun outside(previous: TextRange) = TextFieldValue(text, if (cursorAtEnd) TextRange(text.length) else previous)
    var value by remember { mutableStateOf(outside(TextRange.Zero)) }
    if (value.text != text) value = outside(value.selection)
    return OneLineField(value) { typed ->
        val before = value.text
        value = if (isName) oneLineEdit(value, typed) else typed
        if (value.text != before) onText(value.text)
    }
}

/**
 * [typed] as the field keeps it after [previous]. A moved cursor edits nothing, so a stored name with line breaks
 * stays as it is. A one-line field may report such a move with the line feeds already turned into spaces (its
 * semantics set-selection action does), so that report is no edit either.
 */
internal fun oneLineEdit(
    previous: TextFieldValue,
    typed: TextFieldValue,
): TextFieldValue {
    if (typed.text == previous.text || typed.text == previous.text.replace('\n', ' ')) {
        return typed.copy(text = previous.text)
    }

    fun moved(offset: Int) = Validation.oneLine(typed.text.substring(0, offset)).length
    return TextFieldValue(
        Validation.oneLine(typed.text),
        TextRange(moved(typed.selection.start), moved(typed.selection.end)),
        typed.composition?.let { TextRange(moved(it.start), moved(it.end)) },
    )
}
