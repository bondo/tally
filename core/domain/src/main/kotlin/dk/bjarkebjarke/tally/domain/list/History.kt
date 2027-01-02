package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** An item's values as an add or a removal keeps them (M3.md H7); [createdAt] null: the server has not set it yet. */
data class ItemValues(
    val fields: ItemFields,
    val have: Boolean,
    val createdAt: Instant?,
)

val ListItem.fields get() = ItemFields(name, releaseYear, reReleaseYear)

/** This item as an add or a removal keeps it, with its [createdAt], null while that is this phone's estimate. */
fun ListItem.kept(createdAt: Instant?) = ItemValues(fields, have, createdAt)

/** What one entry of a person's log did to its item (M3.md H7), with the values as the item stores them. */
sealed interface HistoryChange {
    data class Add(
        val item: ItemValues,
    ) : HistoryChange

    /** [mine]: I added the removed item, so I am its adder again when it comes back (H8). */
    data class Remove(
        val item: ItemValues,
        val mine: Boolean,
    ) : HistoryChange

    /** An edit of the [fields] in which [before] and [after] differ; only the values of those mean anything. */
    data class Edit(
        val before: ItemFields,
        val after: ItemFields,
    ) : HistoryChange {
        val fields: Set<ItemField> get() = ItemField.entries.filter { before[it] != after[it] }.toSet()
    }

    /** A tick or untick; the value before is the other one. */
    data class SetHave(
        val have: Boolean,
    ) : HistoryChange

    /** A move in My order: the item's own place before and after it, null: none (M2.md K16). It writes no item. */
    data class Move(
        val before: String?,
        val after: String?,
    ) : HistoryChange
}

/**
 * One entry of a person's log (M3.md H2, H7). [id] starts with the phone's running number at a fixed width, as ids are
 * ordered as text. [at] is the server's time, null only while the server has not confirmed the entry. An Undo or Redo
 * says which change it [undoes] or [redoes], one of the two ([undoes] if both), and of a conflict the [half] it is
 * about; a stored entry names the step before it instead ([NamedStep]), and its reader follows the names to the change.
 * [base]: the newest `updatedAt` my phone had seen when I made the change, for an edit when its sheet opened,
 * not at Save; an Undo that shows the other version had seen what it read for that; null if none (H3).
 */
data class HistoryEntry(
    val id: String,
    val at: Instant?,
    val itemId: String,
    val change: HistoryChange,
    val undoes: String? = null,
    val redoes: String? = null,
    val base: Instant? = null,
    val half: ConflictHalf? = null,
)

/**
 * A change of mine that Undo can take back or Redo put on again: [id], the change's entry (what the next Undo or Redo
 * names is often a later one: [History.named]), and [last], the entry that wrote it last (the change, its Undo or its
 * Redo; of two Undos or two Redos in a row the first, as only that one counts): the next step reverses that one, so a
 * Redo puts back only what the Undo really took. An add of mine that came back with an Undo of a removal has that Undo
 * as its [last], which is about the removal. An edit in conflict has two steps, and the next Undo or Redo names the
 * [half] too (M3.md H5); the Undo of [ConflictHalf.Other] shows what [by] wrote, as far as their logs are there. A
 * removal in conflict has only that step, or two of it, for the name and the check, once an Undo brought the item back.
 * [reverses]: what the next step reverses when that is not [last]'s change. [first]: the change in conflict, or its
 * last Redo as a whole; null when [last] wrote the whole item and no conflict is found. A late Undo or Redo of mine
 * that replaced something unseen has the step of [ConflictHalf.Other] too; [id] is that entry then.
 */
data class HistoryStep(
    val id: String,
    val last: HistoryEntry,
    val half: ConflictHalf? = null,
    val reverses: HistoryChange? = null,
    val first: HistoryEntry? = null,
    val by: Set<String> = emptySet(),
) {
    val change: HistoryChange get() = reverses ?: last.change

    /**
     * No change of mine is left in the item, but a late Undo or Redo of mine, [last], has left it with a value that is
     * not the one from before all of them: this step goes back to that one (M3.md H5).
     */
    val isLeftOver: Boolean get() = half != null && first == null

    /**
     * What others wrote from here on stops the step (H4): for a half of a conflict from [first] on, also after an
     * Undo or Redo of it, which may have landed on a newer value of theirs unseen. So those need a lookup, or notes.
     */
    val since: Instant? get() = (first ?: last).at

    /** What a dropped step is known by: the steps of a conflict, or of two on one change, can have the same [last]. */
    val key: String get() = if (half == null) last.id else "$id ${last.id} $half ${change is HistoryChange.SetHave}"
}

/**
 * What Undo and Redo do next: the last of [undo] and of [redo]; empty: the button is off. [unknown]: the changes that
 * an Undo or Redo names and that are not among the entries, so older ones must be read before the stacks are right.
 * Once the whole log is read, there is nothing more to read for one: the server refuses the Undo of a change that it
 * refused, so such a change is nowhere only while its Undo is not sent, or among the notes of an [OpenHistory], whose
 * writes have no entry on the server. The stacks leave it out.
 * From the newest entries of a longer log an empty [undo], or one whose last step is a left-over
 * ([HistoryStep.isLeftOver]), says only that older ones must be read, and for a left-over the others' logs from my
 * first entry about its item on. If it is neither, take the change that its last step is about (for a late Undo or
 * Redo, the change that it undid or redid), and each one that an entry after that change is about, also an undone one,
 * but no tick, and an add only if it was undone. Of a Redo among them, take also what I did to its item from the change
 * that it put on again up to it: that may stay above it. With nothing unknown, the last of [undo] and of [redo] are
 * right once the entries go back to the [HistoryEntry.base] of all of these (null: all entries), as my other phone's
 * change can have replaced one of mine from that far back unseen.
 * Look again after reading more: another change can be the last then.
 */
data class HistoryStacks(
    val undo: List<HistoryStep>,
    val redo: List<HistoryStep>,
    val unknown: Set<String>,
) {
    val offered: StepsOffered get() = StepsOffered(undo.isNotEmpty(), redo.isNotEmpty())

    /** The step the next tap on Redo ([redo]) or Undo takes. */
    fun next(redo: Boolean): HistoryStep? = (if (redo) this.redo else undo).lastOrNull()
}

/** Whether a tap on Undo and on Redo has a step to take (ITEM-06.4, ITEM-07.4). */
data class StepsOffered(
    val undo: Boolean = false,
    val redo: Boolean = false,
)

/**
 * How the entry of an Undo, or with [redo] of a Redo, says what it is about (M3.md H2, H5): [before], the entry of the
 * step before it of the same change, and of a conflict the [half]. [late], of an Undo only, as the rules refuse it on a
 * Redo: it takes back what [before], itself an Undo or Redo, had replaced unseen, not the change that [before] is
 * about, so a reader follows the names no further. Its half is always [ConflictHalf.Other], which a stored entry then
 * does not say.
 */
data class NamedStep(
    val redo: Boolean,
    val before: String,
    val half: ConflictHalf?,
    val late: Boolean,
)

/** Undo and Redo of one person's own changes in one list, from their log (M3.md H1, H2). */
object History {
    /**
     * The two stacks after my [entries], given in any order, each once: folded by time, then id, those the server has
     * not confirmed last (H2, H7). A change goes on the undo stack and ends the redo; its Undo moves it to the redo
     * stack, its Redo back. A second Undo or Redo of the same change counts once, and one that names no known change
     * does nothing. A Redo that lands after a new change ended the redo still puts its change back on the undo stack,
     * as it wrote the item. [dropped]: the [HistoryStep.key]s of the steps with nothing left to take back (H4), left
     * out till a newer entry of mine that counts (not a second Undo or Redo) writes the change again.
     * Redo is off for an edit, a tick or a removal without a conflict when a later entry of mine wrote over what its
     * Undo left (ITEM-07.4).
     *
     * [others]: the other members' logs of the list by uid, at least from the base of each entry of mine to it, and
     * on to its last Redo as a whole; and once an edit of mine is undone whose value a newer one replaced, from the
     * base of the last edit before the newer one that wrote that value. Null when nobody has looked: then no conflict
     * is found, not with my other phone either, but one that an Undo of mine has shown. What an edit of mine replaced
     * unseen is a step above it, and below that one the step to the value from before both; for a removal it is its
     * own step (H5), and for a late Undo or Redo of mine. Once nothing else of mine is left in an item, what a late one
     * put back is the last step ([HistoryStep.isLeftOver]), not where someone else wrote that field too.
     */
    fun stacks(
        entries: Collection<HistoryEntry>,
        dropped: Set<String> = emptySet(),
        others: Map<String, Collection<HistoryEntry>>? = null,
    ): HistoryStacks {
        val leftOvers = LeftOvers(entries.sortedWith(ORDER), others)
        val fold = StackFold(leftOvers.entries, others, leftOvers.taken)
        val left = { change: HistoryChange -> change is HistoryChange.Move || change.written().isNotEmpty() }
        val shown = { step: HistoryStep -> step.key !in dropped && left(step.change) }
        val named = entries.mapNotNull { it.undoes ?: it.redoes }
        return HistoryStacks(
            leftOvers.addTo(fold.undo.filter(shown), dropped),
            fold.redo.filter(shown).dropLastWhile(fold::overwritten),
            named.toSet() - entries.map { it.id }.toSet(),
        )
    }

    /**
     * How the entry of the next Undo of [step], or with [redo] Redo, names it: by my newest of [entries] about its
     * change, sent or not, which is my last Undo or Redo of either half, else the change itself. So once the server
     * refused a step, it refuses those of that change after it too. Not by [HistoryStep.last]: each half of a
     * conflict has its own, and that of an add which came back with an Undo of a removal is about the removal.
     * [entries]: my log that holds the change, all from it on, without what was refused; my other logs may be in it, as
     * no entry is about a change in another log.
     */
    fun named(
        step: HistoryStep,
        redo: Boolean,
        entries: Collection<HistoryEntry>,
    ): NamedStep {
        val before = entries.filter { step.id == it.id || step.id == (it.undoes ?: it.redoes) }.maxWith(ORDER)
        // Never of a Redo: that names an Undo or Redo of the step.
        val late = before.id == step.id && (before.undoes ?: before.redoes) != null
        return NamedStep(redo, before.id, if (late) ConflictHalf.Other else step.half, late)
    }

    /** By time, then id, those the server has not confirmed last (H2, H7). */
    internal val ORDER = compareBy<HistoryEntry, Instant?>(nullsLast()) { it.at }.thenBy { it.id }
}

internal operator fun ItemFields.get(field: ItemField): Any? =
    when (field) {
        ItemField.Name -> name
        ItemField.ReleaseYear -> releaseYear
        ItemField.ReReleaseYear -> reReleaseYear
    }
