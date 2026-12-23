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

// trace: M3-02 ITEM-06.2 ITEM-06.4 ITEM-07.2 ITEM-07.3 ITEM-07.4

private fun entry(
    id: String,
    at: Int?,
    undoes: String? = null,
    redoes: String? = null,
) = HistoryEntry(id, at?.let { Instant.ofEpochMilli(it.toLong()) }, "Milk", SetHave(true), undoes, redoes)

/** The ids on the two stacks after [entries], each as one text. */
private fun stacksOf(vararg entries: HistoryEntry) =
    History.stacks(entries.toList()).let { all -> listOf(all.undo, all.redo).map { it.joinToString("") { s -> s.id } } }

/** My log as the buttons write it, beside [undo] and [redo], a plain editor's two stacks of ids. */
private class Editor(
    val rnd: Random,
) {
    val log = mutableListOf<HistoryEntry>()
    val undo = mutableListOf<String>()
    val redo = mutableListOf<String>()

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
        log +=
            when {
                kind < 2 && undo.isNotEmpty() -> entry(id, at, undoes = undo.removeLast().also { redo += it })
                kind == 2 && redo.isNotEmpty() -> entry(id, at, redoes = redo.removeLast().also { undo += it })
                else -> entry(id, at).also { undo += id }.also { redo.clear() }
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
            // My other phone's Redo lands after the new change that ended it: it wrote the item, so it can be undone.
            stacksOf(a, undoA, entry("c", 4), entry("r", 5, redoes = "a")) shouldBe listOf("ca", "")
            // The step counts from the first of two Undos, so what someone wrote between them is seen.
            val stacks = History.stacks(listOf(a, undoA, entry("v", 5, undoes = "a")))
            stacks.redo shouldBe listOf(HistoryStep("a", undoA))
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
        }

        test("a dropped step is on neither stack, and the next one is there") {
            val entries = listOf(entry("a", 1), entry("b", 2), entry("c", 3), entry("u", 4, undoes = "c"))
            val stacks = History.stacks(entries, dropped = setOf("b", "c"))
            (stacks.undo.map { it.id } to stacks.redo.map { it.id }) shouldBe (listOf("a") to emptyList())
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
                stacks.undo.map { it.id } shouldBe editor.undo
                stacks.redo.map { it.id } shouldBe editor.redo
                stacks shouldBe History.stacks(editor.log)
                // A second Undo of the same change, from my other phone, right after the first counts once.
                val last = editor.log.last()
                if (last.undoes != null) History.stacks(editor.log + last.copy(id = "999")) shouldBe stacks
            }
        }
    })
