package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import dk.bjarkebjarke.tally.itemsheet.ItemSheetTarget
import dk.bjarkebjarke.tally.itemsheet.ItemSheetUiState

/** What the add and edit item sheets call back (M2-32): the view model's functions, passed on as plain callbacks. */
internal data class ItemSheetCallbacks(
    val onName: (String) -> Unit,
    val onReleaseYear: (String) -> Unit,
    val onReReleaseYear: (String) -> Unit,
    val onHave: (Boolean) -> Unit,
    val onAdd: () -> Unit,
    val onSave: () -> Unit,
    val onClose: () -> Unit,
    val onRemove: () -> Unit,
)

/** The add or edit item sheet while [sheet] holds one (M2-32; ITEM-01, ITEM-02); nothing is drawn otherwise. */
@Composable
internal fun ItemSheetRoute(
    sheet: ItemSheetUiState,
    calls: ItemSheetCallbacks,
) {
    val target = sheet.target ?: return
    val fields =
        ItemFieldsState(
            target.kind,
            ItemSheetText(sheet.name, sheet.releaseYear, sheet.reReleaseYear),
            sheet.errors,
            sheet.duplicateHint,
            sheet.maxYear,
        )
    when (target) {
        is ItemSheetTarget.Add -> {
            AddItemSheet(
                AddItemSheetState(fields, sheet.listFull, sheet.have, sheet.addedName, sheet.addedCount),
                AddItemSheetActions(
                    calls.onName,
                    calls.onReleaseYear,
                    calls.onReReleaseYear,
                    calls.onHave,
                    calls.onAdd,
                    calls.onClose,
                ),
            )
        }

        is ItemSheetTarget.Edit -> {
            EditItemSheet(
                EditItemSheetState(fields, sheet.have),
                EditItemSheetActions(
                    calls.onName,
                    calls.onReleaseYear,
                    calls.onReReleaseYear,
                    calls.onHave,
                    calls.onSave,
                    calls.onClose,
                    calls.onRemove,
                ),
            )
        }
    }
}
