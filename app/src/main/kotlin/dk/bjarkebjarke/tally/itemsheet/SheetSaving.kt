package dk.bjarkebjarke.tally.itemsheet

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.list.ItemDraftErrors
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import java.time.Instant

/**
 * M2-65: the open item sheet in a [SavedStateHandle], as plain values a Bundle holds, so the sheet comes back after the
 * death of the app's process with its target and what was typed. The errors and the hints are not kept: the next check
 * shows them again. A sheet that is closed keeps nothing.
 */
internal object SheetSaving {
    private const val MODE = "sheet.mode"
    private const val LIST = "sheet.list"
    private const val KIND = "sheet.kind"
    private const val NAME = "sheet.name"
    private const val RELEASE = "sheet.release"
    private const val RE_RELEASE = "sheet.reRelease"
    private const val HAVE = "sheet.have"
    private const val MAX_YEAR = "sheet.maxYear"
    private const val ADD = "add"
    private const val EDIT = "edit"
    private const val ITEM = "sheet.item."
    private const val NONE = -1

    fun save(
        handle: SavedStateHandle,
        sheet: ItemSheetUiState,
    ) {
        val target = sheet.target
        handle[MODE] =
            if (target == null) {
                null
            } else if (target is ItemSheetTarget.Edit) {
                EDIT
            } else {
                ADD
            }
        handle[LIST] = target?.listId
        handle[KIND] = target?.kind?.name
        handle[NAME] = sheet.name
        handle[RELEASE] = sheet.releaseYear
        handle[RE_RELEASE] = sheet.reReleaseYear
        handle[HAVE] = sheet.have
        handle[MAX_YEAR] = sheet.maxYear
        saveItem(handle, (target as? ItemSheetTarget.Edit)?.opened)
    }

    /** The sheet as it was saved, or null when none was open. */
    fun restored(handle: SavedStateHandle): ItemSheetUiState? {
        val list: String? = handle[LIST]
        val kind = handle.get<String>(KIND)?.let { runCatching { ListKind.valueOf(it) }.getOrNull() }
        val target =
            when {
                list == null || kind == null -> null
                handle.get<String>(MODE) == ADD -> ItemSheetTarget.Add(list, kind)
                handle.get<String>(MODE) == EDIT -> restoredItem(handle)?.let { ItemSheetTarget.Edit(list, kind, it) }
                else -> null
            }
        return target?.let {
            ItemSheetUiState(
                target = it,
                name = handle.get<String>(NAME).orEmpty(),
                releaseYear = handle.get<String>(RELEASE).orEmpty(),
                reReleaseYear = handle.get<String>(RE_RELEASE).orEmpty(),
                have = handle.get<Boolean>(HAVE) ?: false,
                errors = ItemDraftErrors(null, null, null),
                maxYear = handle.get<Int>(MAX_YEAR) ?: 0,
            )
        }
    }

    private fun saveItem(
        handle: SavedStateHandle,
        item: ListItem?,
    ) {
        handle[ITEM + "id"] = item?.id
        handle[ITEM + "name"] = item?.name
        handle[ITEM + "have"] = item?.have
        handle[ITEM + "release"] = item?.releaseYear ?: NONE
        handle[ITEM + "reRelease"] = item?.reReleaseYear ?: NONE
        handle[ITEM + "createdBy"] = item?.createdBy
        handle[ITEM + "updatedBy"] = item?.updatedBy
        handle[ITEM + "createdAt"] = item?.createdAt?.toEpochMilli()
        handle[ITEM + "updatedAt"] = item?.updatedAt?.toEpochMilli()
    }

    private fun restoredItem(handle: SavedStateHandle): ListItem? {
        val id = handle.get<String>(ITEM + "id")
        val name = handle.get<String>(ITEM + "name")
        val times =
            handle.get<Long>(ITEM + "createdAt")?.let { c ->
                handle.get<Long>(ITEM + "updatedAt")?.let { c to it }
            }
        return id?.let { i ->
            name?.let { n ->
                times?.let { (created, updated) ->
                    ListItem(
                        id = i,
                        name = n,
                        have = handle.get<Boolean>(ITEM + "have") ?: false,
                        releaseYear = handle.get<Int>(ITEM + "release")?.takeIf { it != NONE },
                        reReleaseYear = handle.get<Int>(ITEM + "reRelease")?.takeIf { it != NONE },
                        createdBy = handle.get<String>(ITEM + "createdBy"),
                        createdAt = Instant.ofEpochMilli(created),
                        updatedAt = Instant.ofEpochMilli(updated),
                        updatedBy = handle.get<String>(ITEM + "updatedBy"),
                    )
                }
            }
        }
    }
}

private val ItemSheetTarget.listId: String
    get() =
        when (this) {
            is ItemSheetTarget.Add -> listId
            is ItemSheetTarget.Edit -> listId
        }
