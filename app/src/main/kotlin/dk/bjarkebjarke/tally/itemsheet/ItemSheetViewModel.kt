package dk.bjarkebjarke.tally.itemsheet

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.ListValidation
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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject

sealed interface ItemSheetTarget {
    val kind: ListKind

    data class Add(
        val listId: String,
        override val kind: ListKind,
    ) : ItemSheetTarget

    data class Edit(
        val listId: String,
        override val kind: ListKind,
        val opened: ListItem,
    ) : ItemSheetTarget
}

/**
 * [target] null is no sheet; [errors] are the ones shown, from the last Add or Save. [addedName] is the item the last
 * Add added, until a text field is edited or the next Add; [addedCount] counts the sheet's adds.
 */
data class ItemSheetUiState(
    val target: ItemSheetTarget? = null,
    val name: String = "",
    val releaseYear: String = "",
    val reReleaseYear: String = "",
    val have: Boolean = false,
    val errors: ItemDraftErrors = ItemDraftErrors(null, null, null),
    val duplicateHint: Boolean = false,
    val listFull: Boolean = false,
    val maxYear: Int = 0,
    val addedName: String? = null,
    val addedCount: Int = 0,
)

/**
 * The add and edit item sheets' state and writes (M2-32.2; ITEM-01, ITEM-02). The year comes from [now] (UTC).
 */
@HiltViewModel
class ItemSheetViewModel(
    private val items: Items,
    private val now: () -> Long,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    @Inject
    constructor(items: Items, savedState: SavedStateHandle) : this(items, System::currentTimeMillis, savedState)

    // An open sheet survives the death of the process (M2-65): its state is kept in [savedState] as it changes.
    private val state = MutableStateFlow(SheetSaving.restored(savedState) ?: fresh())
    val uiState: StateFlow<ItemSheetUiState> = state.asStateFlow()

    init {
        state.onEach { SheetSaving.save(savedState, it) }.launchIn(viewModelScope)
    }

    private var listItems = emptyList<ListItem>()
    private var writing = false

    fun openAdd(
        listId: String,
        kind: ListKind,
        listItems: List<ListItem>,
    ) {
        this.listItems = listItems
        state.value = withHint(fresh().copy(target = ItemSheetTarget.Add(listId, kind)), listItems)
    }

    fun openEdit(
        listId: String,
        kind: ListKind,
        item: ListItem,
        listItems: List<ListItem>,
    ) {
        this.listItems = listItems
        val opened =
            fresh().copy(
                target = ItemSheetTarget.Edit(listId, kind, item),
                name = item.name,
                releaseYear = item.releaseYear?.toString().orEmpty(),
                reReleaseYear = item.reReleaseYear?.toString().orEmpty(),
                have = item.have,
            )
        state.value = withHint(opened, listItems)
    }

    fun listItems(listItems: List<ListItem>) {
        this.listItems = listItems
        state.update { withHint(it, listItems) }
    }

    // A field also reports the text it already has (a cursor or composing-region change): that edits nothing, so it
    // keeps the errors and the full-list message.
    fun setName(text: String) {
        if (text != state.value.name) {
            state.change(listItems) {
                copy(name = text, listFull = false, addedName = null, errors = errors.copy(name = null))
            }
        }
    }

    fun setReleaseYear(text: String) {
        if (text != state.value.releaseYear) {
            state.change(listItems) {
                copy(
                    releaseYear = text,
                    listFull = false,
                    addedName = null,
                    errors = errors.copy(releaseYear = null),
                )
            }
        }
    }

    fun setReReleaseYear(text: String) {
        if (text != state.value.reReleaseYear) {
            state.change(listItems) {
                copy(
                    reReleaseYear = text,
                    listFull = false,
                    addedName = null,
                    errors = errors.copy(reReleaseYear = null),
                )
            }
        }
    }

    fun setHave(have: Boolean) = state.change(listItems) { copy(have = have) }

    /**
     * Adds the typed item (ITEM-01): an invalid draft writes nothing; Added empties the fields, the sheet stays open.
     * What was typed or ticked while the add was on its way is kept, and a sheet opened since is left alone (M2-338).
     * [onAdded] gets the list and the new item's check, also when the sheet was closed since (ITEM-05.9).
     */
    fun add(onAdded: (listId: String, have: Boolean) -> Unit = { _, _ -> }) {
        val sheet = state.value
        val target = sheet.target as? ItemSheetTarget.Add ?: return
        val fields = state.valid(sheet, target.kind, now(), listItems) ?: return
        write {
            val added = items.add(target.listId, fields, sheet.have)
            when {
                added is ItemAdd.Added -> {
                    state.change(listItems, target) { emptied(sheet, fields.name) }
                    onAdded(target.listId, sheet.have)
                }

                added == ItemAdd.ListFull -> {
                    state.change(listItems, target) { copy(listFull = true, addedName = null) }
                }

                // the message waits behind the sheet (M2-372)
                added == ItemAdd.NoRoom && state.value.target === target -> {
                    close()
                }
            } // Failed, or a refusal the draft check rules out: the text stays
        }
    }

    /** Saves the edit (ITEM-02): an invalid draft writes nothing; any answer of a valid one closes the sheet. */
    fun save() {
        val sheet = state.value
        val target = sheet.target as? ItemSheetTarget.Edit ?: return
        val fields = state.valid(sheet, target.kind, now(), listItems) ?: return
        write {
            // The item as the sheet opened it, never the open list's item now (M2-19.1).
            val saved = items.save(target.listId, target.opened, fields, sheet.have)
            // Saved, Removed (told of on Items.denials) and Failed close; a refusal the draft check rules out does not,
            // and neither closes a sheet opened since (M2-338)
            val refused = saved is ItemSave.InvalidName || saved is ItemSave.InvalidYears
            if (!refused && state.value.target === target) close()
        }
    }

    fun close() {
        state.value = fresh()
    }

    /** No sheet; [ItemSheetUiState.maxYear] is the largest year the fields accept now (L15). */
    private fun fresh() = ItemSheetUiState(maxYear = ListValidation.maxYear(yearOf(now())))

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
    val year = yearOf(nowMillis)
    return when (val check = ItemDraft.check(kind, sheet.name, sheet.releaseYear, sheet.reReleaseYear, year)) {
        is ItemDraftCheck.Valid -> {
            check.fields
        }

        is ItemDraftCheck.Invalid -> {
            change(listItems) { copy(errors = check.errors, addedName = null) }
            null
        }
    }
}

/** [edit] of the open sheet; with [only], of that sheet alone, not of one opened since. */
private fun MutableStateFlow<ItemSheetUiState>.change(
    listItems: List<ListItem>,
    only: ItemSheetTarget? = null,
    edit: ItemSheetUiState.() -> ItemSheetUiState,
) = update {
    val wanted = it.target != null && (only == null || it.target === only)
    if (wanted) withHint(it.edit(), listItems) else it
}

/** This sheet after [sent]'s item was added as [name]: each field still holding what was sent is emptied. */
private fun ItemSheetUiState.emptied(
    sent: ItemSheetUiState,
    name: String,
) = copy(
    name = this.name.takeIf { ListValidation.normalizedItemName(it) != name }.orEmpty(),
    releaseYear = releaseYear.takeIf { it != sent.releaseYear }.orEmpty(),
    reReleaseYear = reReleaseYear.takeIf { it != sent.reReleaseYear }.orEmpty(),
    have = have && !sent.have,
    addedName = name,
    addedCount = addedCount + 1,
)

/** [sheet] with the quiet "Already in this list" hint (OQ-11) for its name; the edited item is left out. */
private fun withHint(
    sheet: ItemSheetUiState,
    listItems: List<ListItem>,
): ItemSheetUiState {
    val edited = (sheet.target as? ItemSheetTarget.Edit)?.opened?.id
    return sheet.copy(duplicateHint = hasDuplicateName(sheet.name, listItems, edited))
}

private fun yearOf(nowMillis: Long): Int = Instant.ofEpochMilli(nowMillis).atZone(ZoneOffset.UTC).year
