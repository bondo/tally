package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// ITEM-07.3 in part: the fold takes my entries only, so someone else's change cannot end my redo.
// trace: M3-02 ITEM-06.2 ITEM-06.4 ITEM-07.2 ITEM-07.3 ITEM-07.4

/** An entry on Milk or Bread by the change it is about: `a` on Milk, `b` and `c` on Bread. */
private fun entry(
    id: String,
    at: Int?,
    undoes: String? = null,
    redoes: String? = null,
): HistoryEntry {
    val item = if ((undoes ?: redoes ?: id).last().code % 4 < 2) "Milk" else "Bread"
    return HistoryEntry(id, at?.let { Instant.ofEpochMilli(it.toLong()) }, item, SetHave(true), undoes, redoes)
}

/** The ids on the two stacks after [entries], each as one text. */
private fun stacksOf(
    vararg entries: HistoryEntry,
    dropped: Set<String> = emptySet(),
) = History.stacks(entries.toList(), dropped).let { all ->
    listOf(all.undo, all.redo).map { it.joinToString("") { s -> s.id } }
}

/** My log as the buttons write it, beside [undo] and [redo], a plain editor's two stacks. */
private class Editor(
    val rnd: Random,
) {
    val log = mutableListOf<HistoryEntry>()
    val undo = mutableListOf<HistoryStep>()
    val redo = mutableListOf<HistoryStep>()

    /** A change, an Undo or a Redo, sometimes in the millisecond of the one before (the ids keep the order, H7). */
    fun step() {
        val id = log.size.toString().padStart(3, '0')
        val at =
            (
                log
                    .lastOrNull()
                    ?.at
                    ?.toEpochMilli()
                    ?.toInt() ?: 0
            ) + rnd.nextInt(2)
        val kind = rnd.nextInt(5)
        when {
            kind < 2 && undo.isNotEmpty() -> {
                val step = undo.removeLast().id
                redo += HistoryStep(step, entry(id, at, undoes = step).also { log += it })
            }

            kind == 2 && redo.isNotEmpty() -> {
                val step = redo.removeLast().id
                undo += HistoryStep(step, entry(id, at, redoes = step).also { log += it })
            }

            else -> {
                undo += HistoryStep(id, entry(id, at).also { log += it })
                redo.clear()
            }
        }
    }
}

class HistoryTest :
    FunSpec({
        test("the stacks: a new change ends the redo, a double Undo or Redo counts once, no entries: both empty") {
            val (a, undoA) = entry("a", 1) to entry("u", 3, undoes = "a")
            stacksOf() shouldBe listOf("", "")
            stacksOf(a, entry("b", 2)) shouldBe listOf("ab", "")
            stacksOf(a, entry("b", 2), undoA) shouldBe listOf("b", "a")
            stacksOf(a, entry("b", 2), undoA, entry("v", 4, undoes = "b")) shouldBe listOf("", "ab")
            stacksOf(a, entry("b", 2), undoA, entry("v", 4, undoes = "a")) shouldBe listOf("b", "a")
            stacksOf(a, undoA, entry("r", 4, redoes = "a"), entry("s", 5, redoes = "a")) shouldBe listOf("a", "")
            stacksOf(a, undoA, entry("c", 4)) shouldBe listOf("c", "")
            // My other phone's second Undo lands after the new change that ended the redo: the redo stays ended.
            stacksOf(a, undoA, entry("c", 4), entry("v", 5, undoes = "a")) shouldBe listOf("c", "")
            // My other phone's Redo lands after the new change that ended it: it wrote the item, so it can be undone.
            stacksOf(a, undoA, entry("c", 4), entry("r", 5, redoes = "a")) shouldBe listOf("ca", "")
            // The step counts from the first of two Undos, so what someone wrote between them is seen.
            val stacks = History.stacks(listOf(a, undoA, entry("v", 5, undoes = "a")))
            stacks.redo shouldBe listOf(HistoryStep("a", undoA))
            val redoA = entry("r", 4, redoes = "a")
            History.stacks(listOf(a, undoA, redoA, entry("s", 5, redoes = "a"))).undo shouldBe
                listOf(HistoryStep("a", redoA))
        }

        test("the order: by time, then id, and what the server has not confirmed last") {
            stacksOf(entry("a", null), entry("0", null), entry("c", 2), entry("b", 2), entry("d", 1)) shouldBe
                listOf("dbc0a", "")
        }

        test("an Undo or Redo of an unknown change does nothing, and says what is missing") {
            val odd = listOf(entry("u", 2, undoes = "x"), entry("r", 3, redoes = "y"), entry("v", 4, undoes = "u"))
            stacksOf(entry("a", 1), *odd.toTypedArray()) shouldBe listOf("a", "")
            stacksOf(entry("a", 1), entry("r", 2, redoes = "a")) shouldBe listOf("a", "")
            History.stacks(odd).unknown shouldBe setOf("x", "y")
            // The whole log: my tick `x` was refused as Anna had ticked first, but its Undo was not, so `x` is nowhere.
            val whole = listOf(entry("a", 1), entry("u", 2, undoes = "x"), entry("b", 3))
            stacksOf(*whole.toTypedArray()) shouldBe listOf("ab", "")
            History.stacks(whole).unknown shouldBe setOf("x")
        }

        test("a dropped step is on neither stack till an entry of mine writes its change again") {
            val (a, undoA) = entry("a", 1) to entry("u", 3, undoes = "a")
            stacksOf(a, entry("b", 2), dropped = setOf("b")) shouldBe listOf("a", "")
            stacksOf(a, undoA, dropped = setOf("u")) shouldBe listOf("", "")
            // Dropped here as Anna had changed it, but my other phone's Undo, made before it saw that, lands later.
            stacksOf(a, undoA, dropped = setOf("a")) shouldBe listOf("", "a")
            val redoA = entry("r", 4, redoes = "a")
            stacksOf(a, undoA, redoA, dropped = setOf("r")) shouldBe listOf("", "")
            stacksOf(a, undoA, redoA, dropped = setOf("a")) shouldBe listOf("a", "")
        }

        // The newest entries of a longer log (H7, M3-16): all of them undone, older ones still to undo.
        test("the newest entries alone give the redo, and no undo does not say that nothing is left") {
            val log = listOf(entry("a", 1), entry("b", 2), entry("u", 3, undoes = "b"))
            stacksOf(*log.toTypedArray()) shouldBe listOf("a", "b")
            stacksOf(log[1], log[2]) shouldBe listOf("", "b")
            History.stacks(log.drop(1)).unknown shouldBe emptySet()
            History.stacks(log.drop(2)).unknown shouldBe setOf("b")
        }

        test("an edit's fields are those whose value it changes") {
            val old = ItemFields("Milk", 1979, 2003)
            Edit(old, old).fields shouldBe emptySet()
            Edit(old, old.copy(name = "Oat milk")).fields shouldBe setOf(ItemField.Name)
            Edit(old, old.copy(releaseYear = null)).fields shouldBe setOf(ItemField.ReleaseYear)
            Edit(old, ItemFields("Oat milk", 1980, 2004)).fields shouldBe ItemField.entries.toSet()
            Edit(old, old.copy(reReleaseYear = 2004)).fields shouldBe setOf(ItemField.ReReleaseYear)
        }

        test("random changes, Undos and Redos: the stacks are a plain editor's, in any order of arrival") {
            checkAll(500, Arb.long()) { seed ->
                val editor = Editor(Random(seed))
                repeat(25) { editor.step() }
                val stacks = History.stacks(editor.log.shuffled(editor.rnd))
                stacks shouldBe HistoryStacks(editor.undo, editor.redo, emptySet())
                // A second Undo of the same change, from my other phone, right after the first counts once.
                val last = editor.log.last()
                if (last.undoes != null) History.stacks(editor.log + last.copy(id = "999")) shouldBe stacks
            }
        }
    })
