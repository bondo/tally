package dk.bjarkebjarke.tally.itemsheet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDraft
import dk.bjarkebjarke.tally.domain.list.ItemDraftCheck
import dk.bjarkebjarke.tally.domain.list.ItemDraftErrors
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.hasDuplicateName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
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

/**
 * The add and edit item sheets' state and writes (M2-32.2; ITEM-01, ITEM-02). The sheets are stateless over this state.
 * The current year comes from [now] (UTC), as [dk.bjarkebjarke.tally.openlist.OpenListViewModel]'s clock does.
 */
@HiltViewModel
class ItemSheetViewModel(
    private val items: Items,
    private val now: () -> Long,
) : ViewModel() {
    @Inject
    constructor(items: Items) : this(items, System::currentTimeMillis)

    private val state = MutableStateFlow(ItemSheetUiState())
    val uiState: StateFlow<ItemSheetUiState> = state

    private var listItems: List<ListItem> = emptyList()
    private var writing = false

    fun openAdd(
        listId: String,
        kind: ListKind,
        listItems: List<ListItem>,
    ) {
        this.listItems = listItems
        state.value = withHint(ItemSheetUiState(target = ItemSheetTarget.Add(listId, kind)), listItems)
    }

    fun openEdit(
        listId: String,
        kind: ListKind,
        item: ListItem,
        listItems: List<ListItem>,
    ) {
        this.listItems = listItems
        val opened =
            ItemSheetUiState(
                target = ItemSheetTarget.Edit(listId, kind, item),
                name = item.name,
                releaseYear = item.releaseYear?.toString().orEmpty(),
                reReleaseYear = item.reReleaseYear?.toString().orEmpty(),
                have = item.have,
            )
        state.value = withHint(opened, listItems)
    }

    /** The open list's items as they change, for the quiet hint. */
    fun listItems(listItems: List<ListItem>) {
        this.listItems = listItems
        state.update { withHint(it, listItems) }
    }

    fun setName(text: String) =
        state.change(listItems) {
            copy(name = text, listFull = false, errors = errors.copy(name = null))
        }

    fun setReleaseYear(text: String) =
        state.change(listItems) { copy(releaseYear = text, listFull = false, errors = errors.copy(releaseYear = null)) }

    fun setReReleaseYear(text: String) =
        state.change(listItems) {
            copy(reReleaseYear = text, listFull = false, errors = errors.copy(reReleaseYear = null))
        }

    fun setHave(have: Boolean) = state.change(listItems) { copy(have = have) }

    /** Adds the typed item (ITEM-01): an invalid draft writes nothing; Added clears the text, the sheet stays open. */
    fun add() {
        val sheet = state.value
        val target = sheet.target as? ItemSheetTarget.Add ?: return
        val fields = state.valid(sheet, target.kind, now(), listItems) ?: return
        write {
            when (items.add(target.listId, fields)) {
                is ItemAdd.Added -> {
                    state.change(listItems) { copy(name = "", releaseYear = "", reReleaseYear = "", listFull = false) }
                }

                ItemAdd.ListFull -> {
                    state.change(listItems) { copy(listFull = true) }
                }

                // Failed, or a refusal the draft check rules out: the text stays
                else -> {
                    state.change(listItems) { this }
                }
            }
        }
    }

    /** Saves the edit (ITEM-02): an invalid draft writes nothing; any answer of a valid one closes the sheet. */
    fun save() {
        val sheet = state.value
        val target = sheet.target as? ItemSheetTarget.Edit ?: return
        val fields = state.valid(sheet, target.kind, now(), listItems) ?: return
        write {
            // The item as the sheet opened it, never the open list's item now (M2-19.1).
            when (items.save(target.listId, target.opened, fields, sheet.have)) {
                is ItemSave.InvalidName, is ItemSave.InvalidYears -> Unit

                // ruled out by the draft check
                else -> close() // Saved, Removed (M2-33's message) and Failed
            }
        }
    }

    /** Done (add) and Cancel (edit): closes without writing; text not added is dropped. */
    fun close() {
        state.value = ItemSheetUiState()
    }

    /** One write at a time: a second tap while the first is on its way does nothing. */
    private val write: (suspend () -> Unit) -> Unit = { block ->
        if (!writing) {
            writing = true
            viewModelScope.launch {
                try {
                    block()
                } finally {
                    writing = false
                }
            }
        }
    }
}

/** The fields to send, or null after the errors of the draft are shown. The year is the current one, in UTC. */
private fun MutableStateFlow<ItemSheetUiState>.valid(
    sheet: ItemSheetUiState,
    kind: ListKind,
    nowMillis: Long,
    listItems: List<ListItem>,
): ItemFields? {
    val year = Instant.ofEpochMilli(nowMillis).atZone(ZoneOffset.UTC).year
    return when (val check = ItemDraft.check(kind, sheet.name, sheet.releaseYear, sheet.reReleaseYear, year)) {
        is ItemDraftCheck.Valid -> {
            check.fields
        }

        is ItemDraftCheck.Invalid -> {
            change(listItems) { copy(errors = check.errors) }
            null
        }
    }
}

private fun MutableStateFlow<ItemSheetUiState>.change(
    listItems: List<ListItem>,
    edit: ItemSheetUiState.() -> ItemSheetUiState,
) = update { if (it.target == null) it else withHint(it.edit(), listItems) }

/** [sheet] with the quiet "Already in this list" hint (OQ-11) for its name; the edited item is left out. */
private fun withHint(
    sheet: ItemSheetUiState,
    listItems: List<ListItem>,
): ItemSheetUiState {
    val edited = (sheet.target as? ItemSheetTarget.Edit)?.opened?.id
    return sheet.copy(duplicateHint = hasDuplicateName(sheet.name, listItems, edited))
}
