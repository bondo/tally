package dk.bjarkebjarke.tally.openlist

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearError
import dk.bjarkebjarke.tally.domain.list.ItemDraftErrors
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.rememberOneLineField

/** What the shared item fields show: the typed text, the errors of the last check and the quiet duplicate hint. */
internal data class ItemFieldsState(
    val kind: ListKind,
    val text: ItemSheetText,
    val errors: ItemDraftErrors?,
    val duplicateHint: Boolean,
    val maxYear: Int,
)

internal data class ItemFieldsActions(
    val onName: (String) -> Unit,
    val onReleaseYear: (String) -> Unit,
    val onReReleaseYear: (String) -> Unit,
    val onLast: () -> Unit,
)

/**
 * The fields of the add and edit sheets (wireframes 07, 08, 23): the name and, on a collection, the two optional
 * years side by side, or stacked when an empty label does not fit half the width. [focus] holds the cursor; the
 * keyboard action of the last field is [ItemFieldsActions.onLast].
 */
@Composable
internal fun ItemFields(
    state: ItemFieldsState,
    actions: ItemFieldsActions,
    focus: ItemFocus,
) {
    val hasYears = state.kind == ListKind.COLLECTION
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.s)) {
        NameField(state, actions, focus, hasYears)
        if (hasYears) {
            YearFields(state, actions, focus)
        }
    }
}

@Composable
private fun NameField(
    state: ItemFieldsState,
    actions: ItemFieldsActions,
    focus: ItemFocus,
    hasYears: Boolean,
) {
    val error = state.errors?.name?.let { stringResource(it.text()) }
    val field = rememberOneLineField(state.text.name, actions.onName, cursorAtEnd = true)
    focus.Place(ItemField.NAME)
    OutlinedTextField(
        field.value,
        field.onValueChange,
        with(focus) { Modifier.fillMaxWidth().itemField(ItemField.NAME) }.semantics { if (error != null) error(error) },
        label = { Text(stringResource(R.string.item_sheet_name)) },
        isError = error != null,
        trailingIcon = error?.let { { ErrorIcon() } },
        supportingText =
            nameSupport(error, if (state.duplicateHint) stringResource(R.string.item_sheet_duplicate) else null),
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = if (hasYears) ImeAction.Next else ImeAction.Done,
            ),
        keyboardActions = KeyboardActions(onDone = { actions.onLast() }),
    )
}

/**
 * The field's value for [text], with the cursor at the end of a filled field, so the next key typed appends: on the
 * edit sheet (ITEM-02) and after the screen is recreated.
 */
@Composable
private fun rememberAtEnd(text: String): MutableState<TextFieldValue> {
    val value = remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    if (value.value.text != text) value.value = TextFieldValue(text, TextRange(text.length))
    return value
}

/** The error, else the quiet hint (supporting colour, not the error colour), else nothing. */
private fun nameSupport(
    error: String?,
    hint: String?,
): (@Composable () -> Unit)? = (error ?: hint)?.let { { Text(it) } }

@Composable
private fun YearField(
    state: ItemFieldsState,
    actions: ItemFieldsActions,
    reRelease: Boolean,
    focus: ItemFocus,
    modifier: Modifier = Modifier,
) {
    val error = if (reRelease) state.errors?.reReleaseYear else state.errors?.releaseYear
    val range = stringResource(R.string.item_sheet_year_range, ListValidation.MIN_YEAR, state.maxYear)
    val errorText = range.takeIf { error != null }
    val label = if (reRelease) R.string.item_sheet_re_release_year else R.string.item_sheet_release_year
    val ime = if (reRelease) ImeAction.Done else ImeAction.Next
    val field = if (reRelease) ItemField.RE_RELEASE_YEAR else ItemField.RELEASE_YEAR
    var value by rememberAtEnd(if (reRelease) state.text.reReleaseYear else state.text.releaseYear)
    focus.Place(field)
    OutlinedTextField(
        value,
        {
            value = it
            if (reRelease) actions.onReReleaseYear(it.text) else actions.onReleaseYear(it.text)
        },
        with(focus) { modifier.itemField(field) }.semantics { if (errorText != null) error(errorText) },
        label = { Text(stringResource(label)) },
        isError = errorText != null,
        trailingIcon = errorText?.let { { ErrorIcon() } },
        supportingText = { Text(errorText ?: stringResource(R.string.item_sheet_optional)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ime),
        keyboardActions = KeyboardActions(onDone = { actions.onLast() }),
    )
}

@Composable
private fun ErrorIcon() {
    Icon(painterResource(R.drawable.ic_error), null, tint = MaterialTheme.colorScheme.error)
}

@StringRes
private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.item_sheet_name_empty
        NameError.TooLong -> R.string.item_sheet_name_long
    }

/**
 * The two years side by side; stacked when an empty label, at the body size it has before it floats, does not fit
 * half the width on one line (a Danish "Genudgivelsesår" at 360 dp or at a large font scale).
 */
@Composable
private fun YearFields(
    state: ItemFieldsState,
    actions: ItemFieldsActions,
    focus: ItemFocus,
) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyLarge
    val labels =
        listOf(R.string.item_sheet_release_year, R.string.item_sheet_re_release_year).map { stringResource(it) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // The field's own padding (Spacing.l, Material's text field) either side of its label.
        val half = (maxWidth - Spacing.m) / 2 - Spacing.l * 2
        val widest = labels.maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
        if (with(LocalDensity.current) { widest.toDp() } > half) {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.s)) {
                YearField(state, actions, reRelease = false, focus, Modifier.fillMaxWidth())
                YearField(state, actions, reRelease = true, focus, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.m)) {
                YearField(state, actions, reRelease = false, focus, Modifier.weight(1f))
                YearField(state, actions, reRelease = true, focus, Modifier.weight(1f))
            }
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ItemFieldsPreview() {
    TallyTheme {
        Surface {
            ItemFields(
                ItemFieldsState(
                    ListKind.COLLECTION,
                    ItemSheetText("Bell", "1984", "20"),
                    ItemDraftErrors(null, null, YearError.OutOfRange),
                    duplicateHint = true,
                    maxYear = 2076,
                ),
                ItemFieldsActions({}, {}, {}, {}),
                rememberItemFocus(),
            )
        }
    }
}
