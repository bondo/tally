package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

internal enum class ItemField { NAME, RELEASE_YEAR, RE_RELEASE_YEAR }

/**
 * The cursor of an item sheet: the name on open. The field that has it is saved, so a recreated screen (a rotation)
 * puts it back there and not on the name.
 */
internal class ItemFocus(
    private val field: MutableState<ItemField>,
) {
    private val initial = field.value
    private var pending = true
    private val requesters = ItemField.entries.associateWith { FocusRequester() }

    /** Makes this the field [of]: it can be asked for the cursor, and is remembered while it has it. */
    fun Modifier.itemField(of: ItemField): Modifier =
        focusRequester(requesters.getValue(of)).onFocusChanged { if (it.isFocused) field.value = of }

    fun moveToName() {
        requesters.getValue(ItemField.NAME).requestFocus()
    }

    /** Called where the field [of] is composed: asks once for the cursor the sheet opens with, when it is there. */
    @Composable
    fun Place(of: ItemField) {
        if (of != initial) return
        LaunchedEffect(this) {
            withFrameNanos {} // the sheet's window attaches its content first
            if (pending) requesters.getValue(of).requestFocus()
            pending = false
        }
    }
}

@Composable
internal fun rememberItemFocus(): ItemFocus {
    val field = rememberSaveable { mutableStateOf(ItemField.NAME) }
    return remember { ItemFocus(field) }
}
