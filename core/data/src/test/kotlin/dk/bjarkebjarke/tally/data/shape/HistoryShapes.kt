package dk.bjarkebjarke.tally.data.shape

import dk.bjarkebjarke.tally.domain.list.ConflictHalf
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.NamedStep
import java.time.Instant

/**
 * The writes of a list's history (M3.md H7): its start, my log, and each kind of change of an item in one batch with
 * its entry. Two entries of one batch are two forms of it, not sent together. No build sends them before M3-15.1.
 */
internal object HistoryShapes {
    private const val LIST = "lists/{listId}"
    private const val LOG = "$LIST/history/{logId}"
    private val at = Instant.EPOCH
    private val now = Sentinel.ServerTimestamp
    private val old = ItemFields("n", 1999, 2000)
    private val new = ItemFields("m", 2000, 2001)
    private val kept = ItemValues(old, have = true, createdAt = at)
    private val rename = HistoryChange.Edit(old, old.copy(name = "m"))

    val all: List<WriteShape> =
        listOf(
            WriteShape("history.start", Method.Update, LIST, "member", null, ListPayloads.historyStarted()),
            WriteShape("history.log", Method.Set, LOG, "member", null, HistoryPayloads.log("u")),
        ) +
            change("history.add", Method.Set, item("u", now, have = false), count(1, 0)) +
            // The first change of all: the phone has seen nothing from the server, so there is no base.
            entry("history.add", HistoryChange.Add(kept.copy(have = false, createdAt = null)), base = null) +
            // An Undo of a removal: the item with its own createdAt again, and no adder, unless it was me (H8). Mine as
            // in the removal below: the phone never knew when the server made it.
            change("history.restore", Method.Set, item(null, at), count(1, 1)) +
            itemWrite("history.restore", Method.Set, item("u", now), also = ".mine") +
            entry("history.restore", HistoryChange.Add(kept), step(redo = false)) +
            entry(
                "history.restore",
                HistoryChange.Add(kept.copy(createdAt = null)),
                step(redo = false),
                also = ".mine",
            ) +
            change("history.edit", Method.Update, edited(new, ItemField.entries)) +
            entry("history.edit", HistoryChange.Edit(old, new)) +
            change(
                "history.clearYear",
                Method.Update,
                edited(new.copy(releaseYear = null), listOf(ItemField.Name, ItemField.ReleaseYear)),
            ) +
            entry("history.clearYear", HistoryChange.Edit(old, old.copy(name = "m", releaseYear = null))) +
            change("history.tick", Method.Update, ItemPayloads.have(true) + ItemPayloads.stamp("u"), count(0, 1)) +
            entry("history.tick", HistoryChange.SetHave(true)) +
            change("history.remove", Method.Delete, emptyMap(), count(-1, -1)) +
            entry("history.remove", HistoryChange.Remove(kept, mine = false)) +
            // Mine, and removed before the phone knew when the server made it.
            entry("history.remove", HistoryChange.Remove(kept.copy(createdAt = null), mine = true), also = ".mine") +
            undoOrRedo("history.undo", redo = false) +
            undoOrRedo("history.redo", redo = true)

    /** Of a rename, for each change that goes back as an update(): `undoes`, `redoes` and `step` are what is new. */
    private fun undoOrRedo(
        batch: String,
        redo: Boolean,
    ) = change(batch, Method.Update, edited(new, listOf(ItemField.Name))) +
        entry(batch, rename, step(redo)) +
        entry(batch, rename, step(redo, ConflictHalf.Other), also = ".step")

    private fun step(
        redo: Boolean,
        half: ConflictHalf? = null,
    ) = NamedStep(redo, before = "e", half, late = false)

    /** The write of an item, and of its list when it [counts]. */
    private fun change(
        batch: String,
        method: Method,
        fields: Map<String, Any?>,
        counts: Map<String, Any?>? = null,
    ) = listOfNotNull(
        itemWrite(batch, method, fields),
        counts?.let { WriteShape("$batch.list", Method.Update, LIST, "member", batch, it) },
    )

    private fun itemWrite(
        batch: String,
        method: Method,
        fields: Map<String, Any?>,
        also: String = "",
    ) = WriteShape("$batch.item$also", method, "$LIST/items/{itemId}", "member", batch, fields)

    private fun entry(
        batch: String,
        change: HistoryChange,
        step: NamedStep? = null,
        base: Instant? = at,
        also: String = "",
    ) = WriteShape(
        "$batch.entry$also",
        Method.Set,
        "$LOG/changes/{entryId}",
        "member",
        batch,
        HistoryPayloads.entry("i", change, "n", base, step),
    )

    private fun item(
        adder: String?,
        createdAt: Any,
        have: Boolean = true,
    ) = ItemPayloads.item(NewItem("n", have, adder, createdAt, old.releaseYear, old.reReleaseYear)) +
        ItemPayloads.stamp("u")

    private fun edited(
        fields: ItemFields,
        changed: List<ItemField>,
    ) = ItemPayloads.edit(changed, fields) + ItemPayloads.stamp("u")

    /** Which counts a batch changes; the change it is made of does not show in them. */
    private fun count(
        items: Int,
        haves: Int,
    ) = ItemPayloads.counts(ItemBatch(ItemChange.Delete("i"), ItemWrite.Delete, items, haves), "i")
}
