package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemSavePlan
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import java.time.Instant

/**
 * [Items] over memory for [uid]: [seed] puts a list where the server holds it, and an add or Save changes the list and
 * its items as the counted writes would (M2.md L2), each write one second on. Years are checked against [currentYear].
 */
class FakeItems(
    private val uid: String,
    private val currentYear: Int = 2026,
) : Items {
    private val stored = MutableStateFlow<Map<String, OpenList.Open>>(emptyMap())
    private var tick = 0L

    /** A list as the server holds it, for a test's starting state. */
    fun seed(list: TallyList) = write(OpenList.Open(list, emptyList()))

    private fun write(open: OpenList.Open) = stored.update { it + (open.list.id to open) }

    private fun visible(listId: String) = stored.value[listId]?.takeUnless { it.list.deleting }

    private fun next() = Instant.ofEpochSecond(++tick)

    override fun open(listId: String): Flow<OpenList> =
        stored
            .map { it[listId]?.takeUnless { open -> open.list.deleting } ?: OpenList.AccessLost }
            .transformWhile {
                emit(it)
                it != OpenList.AccessLost
            }

    override suspend fun add(
        listId: String,
        fields: ItemFields,
    ): ItemAdd {
        val open = visible(listId)
        val name = ListValidation.itemName(fields.name)
        val years =
            open?.list?.let {
                ListValidation.years(
                    it.kind,
                    fields.releaseYear,
                    fields.reReleaseYear,
                    currentYear,
                )
            }
        return when {
            name != null -> {
                ItemAdd.InvalidName(name)
            }

            open == null -> {
                ItemAdd.Failed
            }

            years != null -> {
                ItemAdd.InvalidYears(years)
            }

            CountedWrites.isFull(open.list.itemCount) -> {
                ItemAdd.ListFull
            }

            else -> {
                val now = next()
                val normalized = ListValidation.normalizedItemName(fields.name)
                val item =
                    ListItem(
                        "item$tick",
                        normalized,
                        false,
                        fields.releaseYear,
                        fields.reReleaseYear,
                        uid,
                        now,
                        now,
                        uid,
                    )
                write(
                    OpenList.Open(
                        open.list.copy(itemCount = open.list.itemCount + 1, updatedAt = now),
                        open.items + item,
                    ),
                )
                ItemAdd.Added(item.id)
            }
        }
    }

    override suspend fun save(
        listId: String,
        itemId: String,
        fields: ItemFields,
        have: Boolean,
    ): ItemSave {
        val open = visible(listId)
        val name = ListValidation.itemName(fields.name)
        val years =
            open?.list?.let {
                ListValidation.years(
                    it.kind,
                    fields.releaseYear,
                    fields.reReleaseYear,
                    currentYear,
                )
            }
        val item = open?.items?.firstOrNull { it.id == itemId }
        return when {
            name != null -> ItemSave.InvalidName(name)
            open == null -> ItemSave.Failed
            years != null -> ItemSave.InvalidYears(years)
            item == null -> ItemSave.Removed
            else -> ItemSave.Saved.also { saved(open, item, fields, have) }
        }
    }

    /** The plan of [ItemSavePlan.of] applied: the edit to the item, the flip to it and the list's `haveCount`. */
    private fun saved(
        open: OpenList.Open,
        item: ListItem,
        fields: ItemFields,
        have: Boolean,
    ) {
        val plan = ItemSavePlan.of(item, fields, have)
        if (plan.changed.isEmpty() && plan.flip == null) return
        val now = next()
        val edited =
            item.copy(
                name = ListValidation.normalizedItemName(fields.name),
                have = have,
                releaseYear = fields.releaseYear,
                reReleaseYear = fields.reReleaseYear,
                updatedAt = now,
                updatedBy = uid,
            )
        val list =
            plan.flip?.let {
                open.list.copy(
                    haveCount = open.list.haveCount + if (it.have) 1 else -1,
                    updatedAt = now,
                )
            }
        write(OpenList.Open(list ?: open.list, open.items.map { if (it.id == item.id) edited else it }))
    }
}
