package dk.bjarkebjarke.tally.domain.list

/** The half of a conflict that a step, or its Undo or Redo entry, is about (M3.md H5; `step` in H7). */
enum class ConflictHalf {
    /** Between what I wrote and the other version. */
    Other,

    /** Between the other version and the value from before both. */
    Before,
}

/**
 * What an edit or a removal of mine replaced unseen (M3.md H3): the values in [fields] of those it [changed], and the
 * check, [have], if I removed an item whose check was not as I saw it, or as my Undo put it back, else null. [mine]:
 * the fields that I had changed myself on another phone, also to the same value; [by]: the uids of who else wrote the
 * rest and the check, as far as their logs are still there.
 */
data class OtherSide(
    val fields: ItemFields,
    val changed: Set<ItemField>,
    val have: Boolean? = null,
    val mine: Set<ItemField> = emptySet(),
    val by: Set<String> = emptySet(),
) {
    /** What it says something about, null for the check, and the item with that. */
    val theirs: Set<ItemField?> get() = if (have == null) changed else changed + null
    val item get() = ItemValues(fields, have ?: false, createdAt = null)
}

/** The other side of a conflict (M3.md H3), and what the two steps of its Undo reverse (H5). */
internal object Conflicts {
    /**
     * What [write], an entry of mine, replaced unseen, by [log], all known entries of its item in order, each with its
     * writer's uid, null for mine: what the last entries between its base and it left. Null: nothing. A value other
     * than the one I saw, after an Undo or Redo also the same one if someone else wrote it; the one [write] left only
     * if an Undo of mine wrote over it. A write without an entry (an older app version) is not a conflict. When their
     * log is gone, or a part of it, my Undo that showed their version says what it was.
     */
    fun otherSide(
        write: HistoryEntry,
        log: List<Pair<String?, HistoryEntry>>,
    ): OtherSide? {
        val change = write.change
        val seen =
            when (change) {
                is HistoryChange.Edit -> ItemValues(change.before, have = false, createdAt = null)
                is HistoryChange.Remove -> change.item
                else -> null
            } ?: return null
        val unseen = unseen(write, log)
        val late = write.undoes != null || write.redoes != null
        val (now, writers) = replay(seen, unseen, late)

        val wrote = change.written().filterNotNull().filter { it in writers }
        val differ = wrote.filter { now.fields[it] != seen.fields[it] }.toSet()
        val theirs = wrote.filter { writers[it] != null }
        // An item comes back as a whole. What I have been shown, or took back, may be as I saw it at first.
        val all = late || (change is HistoryChange.Remove && differ.any { it in theirs })
        val undos = unseen.filter { it.first == GONE }.map { it.second.change }
        val found = differ + theirs.filter { field -> all || undos.any { seen.after(it)[field] != seen[field] } }
        val same = wrote.filter { change is HistoryChange.Edit && now.fields[it] == change.after[it] }
        val changed = found - same.filter { field -> undos.none { field in it.written() } }.toSet()
        val checks = undos.map { seen.after(it).have } + now.have
        val have = now.have.takeIf { change is HistoryChange.Remove && checks.any { check -> check != seen.have } }
        val mine = differ.filter { writers[it] == null }.toSet()
        val by = (changed + setOfNotNull(have).map { null }).mapNotNull { writers[it] }.toSet() - GONE
        return OtherSide(now.fields, changed, have, mine, by)
            .takeIf { changed.isNotEmpty() || mine.isNotEmpty() || have != null }
    }

    /**
     * The item I had [seen] after [unseen], and who wrote each field and the check last. My Undo ([GONE]) wrote only
     * what it changes here: the rest has its writer. Without one it was theirs only if my write, a [late] Undo or
     * Redo, may have replaced the value that it took back.
     */
    private fun replay(
        seen: ItemValues,
        unseen: List<Pair<String?, HistoryEntry>>,
        late: Boolean,
    ): Pair<ItemValues, Map<ItemField?, String?>> {
        val writers = mutableMapOf<ItemField?, String?>()
        val now =
            unseen.fold(seen) { item, (uid, entry) ->
                val next = item.after(entry.change)
                val same = late && (entry.change is HistoryChange.Edit || writers.isEmpty())
                val wrote =
                    entry.change.written().filter { uid != GONE || next[it] != item[it] || (same && it !in writers) }
                writers += wrote.associateWith { uid }
                next
            }
        return now to writers
    }

    /**
     * The entries of [log] that landed before [write] and that my phone had not seen when I made it, and as written by
     * [GONE] each Undo of mine that showed their version, right after those of them that its phone had seen by then: it
     * tells what was there last also when that log is gone, and what landed later still counts over it.
     */
    private fun unseen(
        write: HistoryEntry,
        log: List<Pair<String?, HistoryEntry>>,
    ): List<Pair<String?, HistoryEntry>> {
        val landed = log.takeWhile { (uid, entry) -> uid != null || entry.id != write.id }
        val unseen = landed.filterNot { (_, entry) -> write.saw(entry) }.toMutableList()
        val showed =
            log.filter { (uid, entry) ->
                uid == null && entry.undoes == write.id && entry.half == ConflictHalf.Other
            }
        for ((_, undo) in showed.asReversed()) {
            unseen.add(unseen.indexOfLast { (uid, entry) -> uid != GONE && undo.saw(entry) } + 1, GONE to undo)
        }
        return unseen
    }

    /** My phone had seen [entry] on the server when I made this one. */
    fun HistoryEntry.saw(entry: HistoryEntry) = entry.at != null && base != null && entry.at <= base

    /**
     * What the step that has yet to show [shows] of [side] reverses on the item as I [left] it: its Undo writes that.
     * After my [removal] it brings the item back so; when an early Undo has done that, the check comes last, by itself.
     */
    fun other(
        left: ItemValues,
        side: OtherSide,
        shows: Set<ItemField?>,
        removal: HistoryChange.Remove?,
    ): HistoryChange {
        val fields = left.fields.with(shows.filterNotNull(), side.fields)
        val have = if (null in shows) side.item.have else left.have
        return when {
            removal != null -> removal.copy(item = left.copy(fields = fields, have = have))
            fields == left.fields && have != left.have -> HistoryChange.SetHave(left.have)
            else -> HistoryChange.Edit(fields, left.fields)
        }
    }

    /**
     * What the step below it reverses, once [side] is shown: its Undo gives the values from before both, of the fields
     * that someone else wrote and of those that [edit] still has on the list, [there]. What I wrote myself has its own
     * step.
     */
    fun before(
        edit: HistoryChange.Edit,
        side: OtherSide,
        there: Set<ItemField>,
    ): HistoryChange.Edit {
        val after = edit.after.with(side.changed, side.fields)
        return HistoryChange.Edit(after.with(there + side.changed - side.mine, edit.before), after)
    }

    /** Stands for who wrote what only my Undo still shows; no uid is empty. */
    private const val GONE = ""
}

/** What this change wrote; null is the check. */
internal fun HistoryChange.written(): Set<ItemField?> =
    when (this) {
        is HistoryChange.Edit -> fields
        is HistoryChange.SetHave -> setOf(null)
        is HistoryChange.Add, is HistoryChange.Remove -> ItemField.entries.toSet() + null
    }

/** The value of [field]; null is the check. */
internal operator fun ItemValues.get(field: ItemField?): Any? = if (field == null) have else fields[field]

/** This item after [change]; after a removal as it was removed. */
internal fun ItemValues.after(change: HistoryChange): ItemValues =
    when (change) {
        is HistoryChange.Edit -> copy(fields = fields.with(change.fields, change.after))
        is HistoryChange.SetHave -> copy(have = change.have)
        is HistoryChange.Add -> change.item
        is HistoryChange.Remove -> change.item
    }
