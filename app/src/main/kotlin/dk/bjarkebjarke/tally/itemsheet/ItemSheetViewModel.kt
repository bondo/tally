package dk.bjarkebjarke.tally.itemsheet

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.list.ItemDraftErrors
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Which sheet is open (M2-32.2). */
sealed interface ItemSheetTarget {
    data class Add(
        val listId: String,
        val kind: ListKind,
    ) : ItemSheetTarget

    /** [opened] is the item as the sheet opened it; Save passes it on as it is (M2-19.1). */
    data class Edit(
        val listId: String,
        val kind: ListKind,
        val opened: ListItem,
    ) : ItemSheetTarget
}

/** The sheet's state: [target] null is no sheet. [errors] are the ones shown (from the last Add or Save). */
data class ItemSheetUiState(
    val target: ItemSheetTarget? = null,
    val name: String = "",
    val releaseYear: String = "",
    val reReleaseYear: String = "",
    val have: Boolean = false,
    val errors: ItemDraftErrors = ItemDraftErrors(null, null, null),
    val duplicateHint: Boolean = false,
    val listFull: Boolean = false,
)

@HiltViewModel
class ItemSheetViewModel(
    private val items: Items,
    private val now: () -> Long,
) : ViewModel() {
    @Inject
    constructor(items: Items) : this(items, System::currentTimeMillis)

    private fun notYet(vararg used: Any?): Nothing = TODO("M2-32.2 stub: ${used.size}")

    private val state = MutableStateFlow(ItemSheetUiState())
    val uiState: StateFlow<ItemSheetUiState> = state

    fun openAdd(
        listId: String,
        kind: ListKind,
        listItems: List<ListItem>,
    ): Unit = notYet(listId, kind, listItems)

    fun openEdit(
        listId: String,
        kind: ListKind,
        item: ListItem,
        listItems: List<ListItem>,
    ): Unit = notYet(listId, kind, item, listItems)

    /** The open list's items as they change, for the hint. */
    fun listItems(listItems: List<ListItem>): Unit = notYet(listItems)

    fun setName(text: String): Unit = notYet(text)

    fun setReleaseYear(text: String): Unit = notYet(text)

    fun setReReleaseYear(text: String): Unit = notYet(text)

    fun setHave(have: Boolean): Unit = notYet(have)

    fun add(): Unit = notYet(items, now)

    fun save(): Unit = TODO()

    /** Done (add) and Cancel (edit): closes without writing; text not added is dropped. */
    fun close(): Unit = TODO()
}
