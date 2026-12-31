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
 * check, [have], if I removed an item whose check was not as I saw it, else null. [mine]: the fields that I had
 * changed myself on another phone, also to the same value, null for the check; [by]: the uids of who else wrote the
 * rest and the check, as far as their logs are still there.
 */
data class OtherSide(
    val fields: ItemFields,
    val changed: Set<ItemField>,
    val have: Boolean? = null,
    val mine: Set<ItemField?> = emptySet(),
    val by: Set<String> = emptySet(),
) {
    /** Nothing of theirs is left to show. */
    val isEmpty get() = changed.isEmpty() && have == null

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
        val (seen, unseen, replay) = found(write, log) ?: return null
        val add = write.change is HistoryChange.Remove && write.undoes != null
        return if (add) ofAdd(seen, unseen, replay) else ofChange(write, seen, unseen, replay)
    }

    /** What someone else is known to have written last of what [write] replaced unseen, by [log]; null is the check. */
    fun hers(
        write: HistoryEntry,
        log: List<Pair<String?, HistoryEntry>>,
    ): Set<ItemField?> {
        val (_, writers) = found(write, log)?.third ?: return emptySet()
        return writers.filterValues { it != null && it != GONE }.keys
    }

    /** The item as I saw it at [write], what of [log] was unseen then, and the item after that with who wrote what. */
    private fun found(
        write: HistoryEntry,
        log: List<Pair<String?, HistoryEntry>>,
    ): Triple<ItemValues, List<Pair<String?, HistoryEntry>>, Pair<ItemValues, Map<ItemField?, String?>>>? {
        val change = write.change
        val seen =
            when (change) {
                is HistoryChange.Edit -> ItemValues(change.before, have = false, createdAt = null)
                is HistoryChange.Remove -> change.item
                else -> null
            } ?: return null
        val unseen = unseen(write, log)
        val late = write.undoes != null || write.redoes != null
        val (now, writers) = replay(seen, unseen, late, log)
        val removal = change is HistoryChange.Remove
        val add = removal && write.undoes != null
        val fields = if (add) change.written() else setOf(null).filter { removal && !late }
        return Triple(seen, unseen, now to writers + theirsAgain(fields, now, unseen))
    }

    /** [otherSide] of a [write] that is not a late Undo of an add: what it replaced of the item after [unseen]. */
    private fun ofChange(
        write: HistoryEntry,
        seen: ItemValues,
        unseen: List<Pair<String?, HistoryEntry>>,
        replay: Pair<ItemValues, Map<ItemField?, String?>>,
    ): OtherSide? {
        val change = write.change
        val late = write.undoes != null || write.redoes != null
        val (now, writers) = replay
        val wrote = change.written().filterNotNull().filter { it in writers }
        val differ = wrote.filter { now.fields[it] != seen.fields[it] }.toSet()
        val theirs = wrote.filter { writers[it] != null }
        // An item comes back as a whole. What I have been shown, or took back, may be as I saw it at first.
        val all = late || (change is HistoryChange.Remove && differ.any { it in theirs })
        val undos = unseen.filter { it.first == GONE }.map { it.second.change }
        val found = differ + theirs.filter { field -> all || undos.any { seen.after(it)[field] != seen[field] } }
        val same = wrote.filter { change is HistoryChange.Edit && now.fields[it] == change.after[it] }
        val again = undos.filter { it !is HistoryChange.Add }.flatMap { it.written() } + writers.late(late)
        val changed = found - same.filter { it !in again }.toSet()
        // Also when she took her tick back, if my Undo had shown that.
        val shown = writers[null].let { it != null && it != GONE } && undos.any { seen.after(it).have != seen.have }
        val check = now.have != seen.have || shown || null in writers.late(late)
        val have = now.have.takeIf { change is HistoryChange.Remove && check }
        val mine = (differ + setOfNotNull(have).map { null }).filter { writers[it] == null }.toSet()
        val by = (changed + setOfNotNull(have).map { null }).mapNotNull { writers[it] }.toSet() - GONE
        return OtherSide(now.fields, changed, have, mine, by)
            .takeIf { changed.isNotEmpty() || mine.isNotEmpty() || have != null }
    }

    /**
     * What my late Undo of an add took off the list; null: nobody else had written the item. It is what they wrote last
     * and what I left other than I had [seen], or if there is none of that, all that was written since.
     */
    private fun ofAdd(
        seen: ItemValues,
        unseen: List<Pair<String?, HistoryEntry>>,
        replay: Pair<ItemValues, Map<ItemField?, String?>>,
    ): OtherSide? {
        val (now, writers) = replay
        val left = writers.filter { (field, uid) -> uid != null || now[field] != seen[field] }.ifEmpty { writers }
        val have = now.have.takeIf { null in left && (it != seen.have || left[null] != GONE) }
        val mine = left.filterValues { it == null }.keys
        val by = left.values.filterNotNull().toSet() - GONE
        return OtherSide(now.fields, left.keys.filterNotNull().toSet(), have, mine, by)
            .takeIf { unseen.any { (uid, _) -> uid != null } }
    }

    /** What someone else wrote last. A [late] one replaced that also when it is what I saw or wrote; else nothing. */
    private fun Map<ItemField?, String?>.late(late: Boolean) = filterValues { late && it != null && it != GONE }.keys

    /**
     * The item I had [seen] after [unseen], and who wrote each field and the check last. My Undo ([GONE]) wrote only
     * what it changes here: the rest has its writer. Without one it was theirs only if my write, a [late] Undo or
     * Redo, may have replaced the value that it took back.
     */
    private fun replay(
        seen: ItemValues,
        unseen: List<Pair<String?, HistoryEntry>>,
        late: Boolean,
        log: List<Pair<String?, HistoryEntry>>,
    ): Pair<ItemValues, Map<ItemField?, String?>> {
        val writers = mutableMapOf<ItemField?, String?>()
        val now =
            unseen.fold(seen) { item, (uid, entry) ->
                // It showed what is left of my other phone's change (H5), which is in my log all the same.
                val showed = (entry.change as? HistoryChange.Edit)?.fields.orEmpty().filter { uid == GONE }
                val left = showed.filter { writers[it] == null }
                // One that brought the item back showed nothing where it is as the removal that it took back had it.
                val was = if (uid == GONE && entry.change is HistoryChange.Add) removed(entry, log) else null
                val next =
                    item.after(entry.change).let { next ->
                        val mine =
                            if (was == null) {
                                left.filter { next[it] == seen[it] }
                            } else {
                                entry.change.written().filter { next[it] == was[it] }
                            }
                        next.with(mine, item)
                    }
                val same = late && (entry.change is HistoryChange.Edit || writers.isEmpty())
                val wrote =
                    entry.change.written().filter { uid != GONE || next[it] != item[it] || (same && it !in writers) }
                writers += wrote.associateWith { uid }
                next
            }
        return now to writers
    }

    /** Who wrote each of the [fields] last, by [unseen], where an Undo of mine left what they had written: they did. */
    private fun theirsAgain(
        fields: Collection<ItemField?>,
        now: ItemValues,
        unseen: List<Pair<String?, HistoryEntry>>,
    ): Map<ItemField?, String?> {
        val again =
            fields.associateWith { field ->
                val wrote = unseen.filter { (uid, entry) -> uid != GONE && field in entry.change.written() }
                val (uid, entry) = wrote.lastOrNull { it.first != null } ?: return@associateWith null
                val undo = wrote.last().let { it.first == null && it.second.undoes != null }
                uid.takeIf { undo && now.after(entry.change)[field] == now[field] }
            }
        return again.filterValues { it != null }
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
     * What a part of the step of a removal that shows [side] reverses on the item as I [left] it: while it is [gone],
     * that, with the other version, so its Undo brings the item back with it. Else the name and years, or the [check].
     */
    fun back(
        left: ItemValues,
        gone: HistoryChange.Remove?,
        side: OtherSide,
        check: Boolean,
    ): HistoryChange? {
        val shown = left.copy(fields = left.fields.with(side.changed, side.fields), have = side.have ?: left.have)
        return when {
            gone != null -> gone.copy(item = shown).takeIf { !check }
            check -> HistoryChange.SetHave(left.have).takeIf { shown.have != left.have }
            else -> HistoryChange.Edit(shown.fields, left.fields) // its Undo writes the other version
        }
    }

    /** Stands for who wrote what only my Undo still shows; no uid is empty. */
    private const val GONE = ""
}

/** The item in the removal of mine, or its last Redo, that [undo] took back, by [log]; null: that was none. */
private fun removed(
    undo: HistoryEntry,
    log: List<Pair<String?, HistoryEntry>>,
): ItemValues? =
    log
        .takeWhile { it.second != undo }
        .filter { (uid, entry) -> uid == null && undo.undoes == (entry.redoes ?: entry.id) }
        .mapNotNull { (_, entry) -> (entry.change as? HistoryChange.Remove)?.item }
        .lastOrNull()

/** What this log of one item holds from my change [id] on, up to [end]. */
internal fun List<Pair<String?, HistoryEntry>>.between(
    id: String,
    end: HistoryEntry,
) = takeWhile { it.second != end }.dropWhile { it.first != null || it.second.id != id }

/**
 * This log of one item has my change [id], and nobody else wrote the item from then on to [end]. None of my entries is
 * among the [shared] either: those replaced what someone else wrote.
 */
internal fun List<Pair<String?, HistoryEntry>>.alone(
    id: String,
    end: HistoryEntry,
    shared: Set<String> = emptySet(),
): Boolean {
    val since = between(id, end)
    return since.isNotEmpty() && since.none { (uid, entry) -> uid != null || entry.id in shared } && end.id !in shared
}

/** What this change wrote; null is the check. */
internal fun HistoryChange.written(): Set<ItemField?> =
    when (this) {
        is HistoryChange.Edit -> fields
        is HistoryChange.SetHave -> setOf(null)
        is HistoryChange.Add, is HistoryChange.Remove -> ItemField.entries.toSet() + null
        is HistoryChange.Move -> emptySet()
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
        is HistoryChange.Move -> this
    }
