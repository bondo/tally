package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemSavePlan
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.UndoAdder
import dk.bjarkebjarke.tally.domain.list.fields
import dk.bjarkebjarke.tally.domain.list.kept
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import java.time.Instant

/**
 * [Items] over memory for [uid]: [seed] puts a list where the server holds it, and an add, a Save, a tick, a delete or
 * an Undo changes the list and its items as the counted writes would (M2.md L2), each write one second on. Years are
 * checked against [currentYear].
 */
class FakeItems(
    private val uid: String,
    private val currentYear: Int = 2026,
) : Items {
    private val stored = MutableStateFlow<Map<String, OpenList.Open>>(emptyMap())
    private var tick = 0L

    /** Undo and Redo of what [uid] did here. */
    override val steps = FakeItemSteps(uid, ::visible, ::next) { stored.write(it) }

    /**
     * The denials of the screens' tests (M2-33): `tryEmit` one to tell the collectors of it. Hot and never failing an
     * emit, as Firestore's: past [DENIALS] not yet collected, the oldest is dropped.
     */
    override val denials = MutableSharedFlow<ItemDenial>(0, DENIALS, BufferOverflow.DROP_OLDEST)

    /** A list and its items as the server holds them; seeding it again is another phone's change. */
    fun seed(
        list: TallyList,
        items: List<ListItem> = emptyList(),
        unconfirmed: Set<String> = emptySet(),
    ) {
        steps.of(list.id)?.seen { ids -> items.filter { it.id in ids } } // before the list shows it
        stored.write(OpenList.Open(list, items, unconfirmed))
    }

    private fun visible(listId: String) = stored.value[listId]?.takeUnless { it.list.deleting }

    private fun next() = Instant.ofEpochSecond(++tick)

    override fun open(listId: String): Flow<OpenList> =
        stored
            .map { it[listId]?.takeUnless { open -> open.list.deleting } ?: OpenList.AccessLost }
            .transformWhile {
                emit(it)
                it != OpenList.AccessLost
            }.onStart { steps.begin(listId) }

    override suspend fun add(
        listId: String,
        fields: ItemFields,
        have: Boolean,
    ): ItemAdd {
        val open = visible(listId)
        val name = ListValidation.itemName(fields.name)
        val years = years(open, fields, currentYear)
        return when {
            name != null -> ItemAdd.InvalidName(name)
            open == null -> ItemAdd.Failed
            !open.list.editable -> ItemAdd.ReadOnly
            years != null -> ItemAdd.InvalidYears(years)
            CountedWrites.isFull(open.list.itemCount) -> ItemAdd.ListFull
            else -> ItemAdd.Added(added(open, fields, have))
        }
    }

    private fun added(
        open: OpenList.Open,
        fields: ItemFields,
        have: Boolean,
    ): String {
        val now = next()
        val name = ListValidation.normalizedItemName(fields.name)
        val item = ListItem("item$tick", name, have, fields.releaseYear, fields.reReleaseYear, uid, now, now, uid)
        steps.of(open.list.id).noted(item.id, null, listOf(HistoryChange.Add(item.kept(now)))) {
            stored.write(counted(open, item.id, item, now))
        }
        return item.id
    }

    override suspend fun save(
        listId: String,
        opened: ListItem,
        fields: ItemFields,
        have: Boolean,
    ): ItemSave {
        val open = visible(listId)
        val name = ListValidation.itemName(fields.name)
        val years = years(open, fields, currentYear)
        val item = open?.items?.firstOrNull { it.id == opened.id }
        return when {
            name != null -> ItemSave.InvalidName(name)
            open == null -> ItemSave.Failed
            !open.list.editable -> ItemSave.ReadOnly
            years != null -> ItemSave.InvalidYears(years)
            item == null -> ItemSave.Removed.also { denials.tryEmit(ItemDenial.gone(listId, opened)) }
            else -> ItemSave.Saved.also { saved(open, item, opened, ItemSavePlan.of(opened, fields, have), fields) }
        }
    }

    override suspend fun setHave(
        listId: String,
        itemId: String,
        have: Boolean,
    ): ItemTick {
        val open = visible(listId)
        val item = open?.items?.firstOrNull { it.id == itemId }
        // no write for a have the copy holds
        val writable = open?.takeIf { it.list.editable }
        if (writable != null && item != null && item.have != have) {
            val now = next()
            steps.of(listId).noted(itemId, item, listOf(HistoryChange.SetHave(have))) {
                stored.write(counted(writable, itemId, item.copy(have = have, updatedAt = now, updatedBy = uid), now))
            }
        }
        return when {
            open == null -> ItemTick.Failed
            !open.list.editable -> ItemTick.ReadOnly
            item == null -> ItemTick.Removed
            else -> ItemTick.Queued
        }
    }

    override suspend fun delete(
        listId: String,
        itemId: String,
    ): ItemDelete {
        val open = visible(listId)
        val item = open?.items?.firstOrNull { it.id == itemId }
        val editable = open?.list?.editable == true
        if (editable && item != null) {
            val removal = HistoryChange.Remove(item.kept(item.createdAt), item.createdBy == uid)
            steps.of(listId).noted(itemId, item, listOf(removal)) { stored.write(counted(open, itemId, null, next())) }
        }
        return when {
            open == null -> ItemDelete.Failed
            !editable -> ItemDelete.ReadOnly
            else -> item?.let(ItemDelete::Deleted) ?: ItemDelete.Removed
        }
    }

    override suspend fun undo(
        listId: String,
        deleted: ListItem,
    ): ItemUndo {
        val open = visible(listId)?.takeIf { deleted.id.isNotBlank() }
        val removal = steps.of(listId)?.removal(deleted.id) // null: the list was not opened, or closed since
        // nothing to send when the copy holds it again, or [steps] took the removal back already
        val back = open?.items?.any { it.id == deleted.id } == true || removal?.last?.undoes != null
        val full = open != null && CountedWrites.isFull(open.list.itemCount)
        val writable = open?.takeIf { it.list.editable }
        if (writable != null && !back && !full) {
            val now = next()
            val adder = UndoAdder.of(deleted.createdBy, uid, writable.list)
            val item = deleted.copy(createdBy = adder, updatedAt = now, updatedBy = uid)
            val add = HistoryChange.Add(item.kept(item.createdAt))
            steps.of(listId).noted(item.id, null, listOf(add), undoes = removal?.id) {
                stored.write(counted(writable, item.id, item, now))
            }
        }
        return when {
            open == null -> ItemUndo.Failed
            !open.list.editable -> ItemUndo.ReadOnly
            full && !back -> ItemUndo.ListFull
            else -> ItemUndo.Queued
        }
    }

    /** [plan] applied to [item], the copy: the changed fields, and the flip unless the copy holds it already. */
    private fun saved(
        open: OpenList.Open,
        item: ListItem,
        opened: ListItem,
        plan: ItemSavePlan,
        fields: ItemFields,
    ) {
        val flip = plan.flip?.takeIf { it.have != item.have }
        if (plan.changed.isEmpty() && flip == null) return
        val now = next()
        val changed = plan.changed
        val edited =
            item.copy(
                name = if (ItemField.Name in changed) ListValidation.normalizedItemName(fields.name) else item.name,
                have = flip?.have ?: item.have,
                releaseYear = if (ItemField.ReleaseYear in changed) fields.releaseYear else item.releaseYear,
                reReleaseYear = if (ItemField.ReReleaseYear in changed) fields.reReleaseYear else item.reReleaseYear,
                updatedAt = now,
                updatedBy = uid,
            )
        val counted = flip?.let { open.list.haveCount + if (it.have) 1 else -1 }
        val list = counted?.let { open.list.copy(haveCount = it, updatedAt = now) } ?: open.list
        val edit = HistoryChange.Edit(opened.fields, fields.copy(name = ListValidation.normalizedItemName(fields.name)))
        val changes = listOfNotNull(edit.takeIf { changed.isNotEmpty() }, flip?.let { HistoryChange.SetHave(it.have) })
        steps.of(list.id).noted(item.id, item, changes) {
            stored.write(open.copy(list = list, items = open.items.map { if (it.id == item.id) edited else it }))
        }
    }
}

private const val DENIALS = 16

private fun MutableStateFlow<Map<String, OpenList.Open>>.write(open: OpenList.Open) =
    update { it + (open.list.id to open) }

private fun years(
    open: OpenList.Open?,
    fields: ItemFields,
    currentYear: Int,
) = open?.let { ListValidation.years(it.list.kind, fields.releaseYear, fields.reReleaseYear, currentYear) }

/**
 * [open] with its item [id] set to [after] (null: deleted; created, at the end, when [open] does not hold it), counted
 * as the batch counts it (M2.md L2), at [now].
 */
internal fun counted(
    open: OpenList.Open,
    id: String,
    after: ListItem?,
    now: Instant,
): OpenList.Open {
    val before = open.items.firstOrNull { it.id == id }
    val created = listOfNotNull(after.takeIf { before == null })
    val items = open.items.mapNotNull { if (it.id == id) after else it } + created
    val (had, has) = listOf(before, after).map { if (it?.have == true) 1 else 0 }
    val list =
        open.list.copy(
            itemCount = open.list.itemCount + items.size - open.items.size,
            haveCount = open.list.haveCount + has - had,
            updatedAt = now,
        )
    return open.copy(
        list = list,
        items = items,
        unconfirmed =
            open.unconfirmed
                .filter {
                    after != null || it != id
                }.toSet(),
    )
}
