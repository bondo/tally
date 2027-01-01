package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What a tap on Undo or Redo of one [OpenHistory] waits for: my changes begun before it, till each is noted ([making],
 * M2-321.1.1); each write noted, till it is settled; and the refused ones, till it is known what follows (M2-321), if
 * its step depends on that ([StepTap.known]): the server is read, or they are held till the refused add of their item,
 * or their refused new list, is there (M2-321.1). So does a move of an item whose add is refused, and the Undo of its
 * first move till the add sent again is there (M3-25.5). Under the lock of its [history], as who waits may be resumed
 * in place and then asks that.
 */
class StepWaits internal constructor(
    private val history: OpenHistory,
) {
    private val unsettled = mutableSetOf<String>()
    private var closed = false

    /** My changes under way: each has begun and is not noted yet ([making]). */
    internal val begun = mutableSetOf<Any>()

    /** Taps go one at a time ([StepTap.inTurn]), and which have the turn or wait for it. */
    internal val turn = Mutex()
    internal val queue = mutableSetOf<StepTap>()

    /** The taps that wait for what I began before them ([StepTap.begun]), so not in the [queue] yet. */
    internal val coming = mutableSetOf<StepTap>()

    /** How many taps were made, and which of them wrote an entry ([StepTap.wrote]). */
    internal var taps = 0
    internal val tapped = mutableMapOf<String, Int>()

    /** How many taps were made when it was known what follows the denial of an entry ([checked]). */
    internal val answered = mutableMapOf<String, Int>()

    /** My adds of an unknown time that were sent again after a move of their item, till the server has them. */
    private val late = mutableSetOf<String>()
    private val changed = MutableStateFlow(0)
    private val settled = MutableStateFlow(true)
    private val checked = MutableStateFlow<Set<String>>(emptySet())

    /** Whether every write noted is settled. */
    val quiet: StateFlow<Boolean> = settled.asStateFlow()

    /** The refused writes, checked or held, till it is known what follows: each is a step again if it is sent again. */
    val checks: StateFlow<Set<String>> = checked.asStateFlow()

    /** Counts what changes: with each, a tap that waits asks again whether it is [StepTap.known]. */
    val changes: StateFlow<Int> get() = changed

    internal fun noted(id: String) = update { unsettled += id }

    internal fun settled(id: String) = update { unsettled -= id }

    /** What follows the denial of the write noted as [id] is not known till [checked]. */
    fun checking(id: String) = update { checked.value += id }

    /** What follows that denial is done: the write was sent again ([OpenHistory.resent]), or will not be. */
    fun checked(id: String) =
        update {
            if (id in checked.value) answered[id] = taps
            checked.value -= id
        }

    /**
     * [again] is sent again: the server may have a move of its item before it. No tap is woken, as each can only wait
     * longer for it: they go on once it is [checked].
     */
    internal fun resent(again: HistoryEntry) {
        val timeless = (again.change as? HistoryChange.Add)?.item?.run { createdAt == null } == true
        val ahead = history.entries.any { it.itemId == again.itemId && it.change is HistoryChange.Move }
        if (timeless && ahead && !closed) late += again.id
    }

    /** The server has the write noted as [id]. */
    fun landed(id: String) = update { late -= id }

    /** Whether the add [id] was sent again after a move of its item and is not answered yet. */
    internal fun late(id: String) = id in late && id !in history.denied

    /** The history is not used any more: a tap goes on, as a sign-out may leave what it waits for unanswered. */
    internal fun end() = update { closed = true }

    /**
     * Runs [change] of mine, from before it reads the phone's copy till it is noted, or came to nothing: a tap made
     * meanwhile waits for that ([StepTap.begun], M2-321.1.1).
     */
    suspend fun <T> making(change: suspend () -> T): T {
        val one = Any()
        update { begun += one }
        return try {
            change()
        } finally {
            update { begun -= one }
        }
    }

    private fun update(change: () -> Unit) =
        synchronized(history) {
            change()
            if (closed) {
                checked.value = emptySet()
                late.clear()
                begun.clear()
            }
            settled.value = closed || unsettled.isEmpty()
            changed.value++
        }
}

/**
 * One tap on Undo or Redo ([redo]) of [history], from when it was made: what it is of is told by the steps there were
 * then, or when it began to wait ([waiting]), a refused change counted as one while it is not known what follows
 * ([StepWaits.checks]). Of taps made at once, each is of the step below the one before it, or like that one when that
 * takes no step.
 */
class StepTap(
    private val history: OpenHistory,
    val redo: Boolean,
) {
    /** The changes this tap passed over. */
    val skipped = SkippedSteps()
    private val number = synchronized(history) { ++history.waits.taps }
    private val earlier = synchronized(history) { history.waits.begun.toSet() } // first: what is noted next is in steps
    private var before: Set<HistoryEntry>? = null
    private var steps = whole()
    private var met = false

    /**
     * Waits till all that I began before the tap is noted, or came to nothing: the tap is of that too. When it [met] a
     * refused change by then, or one ahead of it passed over a change, it is [waiting] from the end of this, also if it
     * is [known] now: so it leaves alone what is noted later. What I begin after the tap is noted later too, unless the
     * phone's copy answers its reads first.
     */
    suspend fun begun() {
        if (earlier.isEmpty()) return
        val waits = history.waits
        synchronized(history) { waits.coming += this }
        try {
            waits.changes.first {
                synchronized(history) {
                    met = met || !known || behindPassing
                    waits.begun.none { it in earlier }
                }
            }
            synchronized(history) { if (met) waiting() else steps = withNew() }
        } finally {
            synchronized(history) { waits.coming -= this }
        }
    }

    /** A tap ahead has passed over a change already. */
    private val behindPassing get() = history.waits.queue.any { it.skipped.count > 0 }

    /** Whether it is known what the tap comes to, whatever follows the denials in [StepWaits.checks]. */
    val known: Boolean
        get() =
            synchronized(history) {
                val next = history.stacks().next(redo)
                lost != null || (whole().lastOrNull() == next && adds(next).none { waitsFor(it, next) })
            }

    /** Its item may not be there, or its place, taken out before the server has [add], would come back (M2.md K16). */
    private fun waitsFor(
        add: String,
        step: HistoryStep?,
    ) = add in history.waits.checks.value ||
        ((step?.change as? HistoryChange.Move)?.before == null && history.waits.late(add))

    /** The name of the item whose change the tap was of, when that was refused and is not sent again: it takes none. */
    val lost: String?
        get() =
            synchronized(history) {
                val refused = history.denied - history.waits.checks.value
                val whole = whole()
                val step = steps.lastOrNull { it in whole || it.id in refused || it.last.id in refused }
                step?.takeUnless { it in whole }?.let { history.name(it.last.itemId) }
            }

    /** The step to take, once [known]. Null also when a later tap wrote it last, or, since [waiting], no tap at all. */
    val next: HistoryStep?
        get() =
            synchronized(history) {
                history.stacks().next(redo)?.takeIf { step ->
                    history.waits.tapped[step.last.id]?.let { it < number } ?: (before?.contains(step.last) != false)
                }
            }

    /**
     * It waits till [known], or it or a tap ahead of it goes on past a step ([skips]), and it leaves alone what is
     * noted from now on. What I began before the tap is noted already ([begun]).
     */
    fun waiting() =
        synchronized(history) {
            if (before == null) {
                before = history.entries.toSet()
                steps = withNew()
            }
        }

    /**
     * Nothing of [step] is left ([moved]: its item has another place since), and it is dropped. Whether the tap passes
     * over it and goes on: not when it, or for a move the add of its item, was refused since the tap, which was then
     * of that one and not of an older one, also when it was sent again.
     */
    fun skips(
        step: HistoryStep,
        moved: Boolean = false,
    ): Boolean =
        synchronized(history) {
            val refused = (adds(step) + step.id + step.last.id).any { (history.waits.answered[it] ?: 0) >= number }
            if (!refused) {
                skipped.add(step, history.name(step.last.itemId), moved)
                (history.waits.queue + this).forEach { tap ->
                    tap.waiting() // what I do from now on is after these taps
                    tap.steps = tap.steps.filter { it.id != step.id } // refused later, it is not what they are of
                }
                history.waits.coming.forEach { tap ->
                    tap.met = true // not waiting yet: what it waits for is before it
                    tap.steps = tap.steps.filter { it.id != step.id }
                }
            }
            !refused
        }

    /**
     * What [step] answers once it is this tap's turn and every write is settled. A null asks it again while the tap is
     * [known], so of taps made at once the first passes over all changes that are gone; else the tap gives its turn
     * away with that null, to wait till it is known.
     */
    suspend fun inTurn(step: suspend () -> ItemStep?): ItemStep? {
        val waits = history.waits
        synchronized(history) {
            if (behindPassing) waiting()
            waits.queue += this
        }
        try {
            return waits.turn.withLock {
                var answer: ItemStep?
                do {
                    waits.quiet.first { it }
                    answer = step()
                } while (answer == null && known)
                answer
            }
        } finally {
            synchronized(history) { waits.queue -= this }
        }
    }

    /** What this tap did was noted as [id]. */
    fun wrote(id: String) = synchronized(history) { history.waits.tapped[id] = number }

    /** My adds of the item that [step] moves: while one is refused, the phone's copy is without the item. */
    private fun adds(step: HistoryStep?): List<String> =
        history.entries
            .filter {
                step?.change is HistoryChange.Move && it.itemId == step.last.itemId &&
                    it.change is HistoryChange.Add
            }.map { it.id }

    /** [steps] and those there are now: an older one may have come back. */
    private fun withNew() = (steps + whole()).distinct().sortedBy { it.last.id }

    private fun whole() =
        synchronized(history) {
            history.stacks(history.denied - history.waits.checks.value).let { if (redo) it.redo else it.undo }
        }
}
