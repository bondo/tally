package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M3-11

private const val HER = "anna"
private const val BO = "bo"
private val MY: String? = null
private val NAME = setOf(ItemField.Name)
private val SAW = ItemFields("Milk")
private val OAT = ItemFields("Oat milk")
private val SKIMMED = ItemFields("Skimmed")

private fun at(n: Int) = Instant.ofEpochMilli(n.toLong())

/**
 * What the last of [entries] replaced unseen, an entry of mine that [names] what it undoes: they are confirmed at 1, 2
 * and so on, their ids too, and my phone had seen what was confirmed up to [seen] (null: nothing).
 */
private fun replaced(
    vararg entries: Pair<String?, HistoryChange>,
    seen: Int? = 0,
    names: (HistoryEntry) -> HistoryEntry = { it },
): OtherSide? {
    val log = entries.mapIndexed { i, (uid, change) -> uid to HistoryEntry("${i + 1}", at(i + 1), "item", change) }
    val write = names(log.last().second.copy(base = seen?.let(::at)))
    return Conflicts.otherSide(write, log.dropLast(1) + (MY to write))
}

private val undoes = { entry: HistoryEntry -> entry.copy(undoes = "1") }
private val redoes = { entry: HistoryEntry -> entry.copy(redoes = "1") }

class OtherSideTest :
    FunSpec({
        val hers = HER to Edit(SAW, OAT)
        val mine = MY to Edit(SAW, SKIMMED)
        val oat = OtherSide(OAT, NAME, by = setOf(HER))

        test("her name that my edit replaced unseen is the other side, unless my phone had seen it") {
            replaced(hers, mine) shouldBe oat
            replaced(hers, mine, seen = null) shouldBe oat
            replaced(hers, mine, seen = 1) shouldBe null
            replaced(hers, HER to Edit(OAT, ItemFields("Soy milk")), mine, seen = 1)?.fields?.name shouldBe "Soy milk"
            replaced(mine) shouldBe null
        }

        test("a write without an entry (an older app version) is not a conflict") {
            replaced(HER to SetHave(true), mine) shouldBe null
        }

        test("the last value before my edit counts, by whoever wrote it, and only one other than I saw and wrote") {
            replaced(hers, BO to Edit(OAT, ItemFields("Soy milk")), mine) shouldBe
                OtherSide(ItemFields("Soy milk"), NAME, by = setOf(BO))
            replaced(hers, HER to Edit(OAT, SAW), mine) shouldBe null
            replaced(HER to Edit(SAW, SKIMMED), mine) shouldBe null
        }

        test("only the fields that both of us wrote are in conflict") {
            val both = HER to Edit(SAW, ItemFields("Oat milk", 1979, 2003))
            replaced(both, MY to Edit(SAW, ItemFields("Skimmed", 1980)))?.changed shouldBe
                setOf(ItemField.Name, ItemField.ReleaseYear)
            replaced(both, MY to Edit(SAW, SAW.copy(reReleaseYear = 2004)))?.changed shouldBe
                setOf(ItemField.ReReleaseYear)
            replaced(hers, MY to Edit(SAW, SAW.copy(releaseYear = 1980))) shouldBe null
            // The writers of the fields in conflict, not of the others.
            val year = BO to Edit(OAT, OAT.copy(releaseYear = 1979))
            replaced(hers, year, mine)?.by shouldBe setOf(HER)
            replaced(hers, year, MY to Edit(SAW, ItemFields("Skimmed", 1980)))?.by shouldBe setOf(HER, BO)
        }

        // H3: of two offline renames in a row only the first is the conflict.
        test("my own write before it is no conflict when my phone knew it, and mine when my other phone made it") {
            replaced(hers, mine, MY to Edit(SKIMMED, ItemFields("Skimmed milk"))) shouldBe null
            replaced(MY to Edit(SAW, OAT), mine) shouldBe OtherSide(OAT, NAME, mine = NAME)
            // The same name on both phones: nothing to show, but the second one changed nothing.
            replaced(mine, mine) shouldBe OtherSide(SKIMMED, emptySet(), mine = NAME)
        }

        test("an Undo or Redo also replaced a name of hers like the one it took back, and never one of mine") {
            val again = arrayOf(HER to Edit(SKIMMED, OAT), HER to Edit(OAT, SKIMMED))
            val undo = MY to Edit(SKIMMED, SAW)
            for (names in listOf(undoes, redoes)) {
                replaced(mine, *again, undo, seen = 1, names = names) shouldBe
                    OtherSide(SKIMMED, NAME, by = setOf(HER))
                replaced(mine, undo, names = names) shouldBe null
            }
            replaced(mine, *again, undo, seen = 1) shouldBe null
        }

        test("a removal replaced the item as they left it, the check too") {
            val seen = ItemValues(SAW, have = false, createdAt = at(0))
            val removal = MY to Remove(seen, mine = false)
            val tick = BO to SetHave(true)
            replaced(hers, removal) shouldBe oat
            replaced(hers, tick, removal) shouldBe OtherSide(OAT, NAME, have = true, by = setOf(HER, BO))
            replaced(tick, removal) shouldBe OtherSide(SAW, emptySet(), have = true, by = setOf(BO))
            replaced(tick, removal, seen = 1) shouldBe null
            replaced(tick, BO to SetHave(false), removal) shouldBe null
            replaced(hers, HER to Edit(OAT, SAW), removal) shouldBe null
            // Once one field of hers counts all do, as the item comes back as a whole.
            val back = HER to Edit(OAT.copy(releaseYear = 1979), OAT)
            replaced(HER to Edit(SAW, OAT.copy(releaseYear = 1979)), back, removal)?.changed shouldBe
                setOf(ItemField.Name, ItemField.ReleaseYear)
            // Bo removed it and put it back with another name.
            val restored = BO to Add(ItemValues(OAT, have = true, createdAt = at(0)))
            replaced(BO to Remove(seen, mine = false), restored, removal) shouldBe
                OtherSide(OAT, ItemField.entries.toSet(), have = true, by = setOf(BO))
            replaced(hers, MY to Add(seen)) shouldBe null
            replaced(tick, MY to SetHave(true)) shouldBe null
        }

        test("before the server confirmed my edit, all that it holds comes before it; what came later never counts") {
            val her = HER to HistoryEntry("1", at(5), "item", hers.second)
            val edit = HistoryEntry("2", null, "item", mine.second, base = at(4))
            Conflicts.otherSide(edit, listOf(her, MY to edit)) shouldBe oat
            Conflicts.otherSide(edit, listOf(MY to edit, her)) shouldBe null
            // Nor has my phone seen on the server what is not confirmed there, whatever the base.
            val sent = MY to edit.copy(id = "1")
            Conflicts.otherSide(edit.copy(base = at(9)), listOf(sent, MY to edit)) shouldBe
                OtherSide(SKIMMED, emptySet(), mine = NAME)
        }

        // M3.md H9: her log goes when she leaves.
        test("her log is gone: my Undo that showed her version says what it was") {
            val shown = { change: HistoryChange, half: ConflictHalf? ->
                HistoryEntry("9", at(9), "item", change, undoes = "2", half = half)
            }
            val edit = HistoryEntry("2", at(2), "item", mine.second, base = at(0))
            val side = { undo: HistoryEntry -> Conflicts.otherSide(edit, listOf(MY to edit, MY to undo)) }
            side(shown(Edit(SKIMMED, OAT), ConflictHalf.Other)) shouldBe OtherSide(OAT, NAME)
            side(shown(Edit(SKIMMED, SAW), ConflictHalf.Before)) shouldBe null
            side(shown(Edit(SKIMMED, SAW), null)) shouldBe null
            side(shown(Edit(SKIMMED, OAT), ConflictHalf.Other).copy(undoes = "3")) shouldBe null
            // Her log is there: what it says counts.
            val undo = shown(Edit(SKIMMED, SAW), ConflictHalf.Other)
            val her = HER to HistoryEntry("1", at(1), "item", hers.second)
            Conflicts.otherSide(edit, listOf(her, MY to edit, MY to undo)) shouldBe oat
            val removal = edit.copy(change = Remove(ItemValues(SAW, false, null), mine = false))
            val back = ItemValues(OAT, have = true, createdAt = null)
            val whole = OtherSide(OAT, ItemField.entries.toSet())
            Conflicts.otherSide(removal, listOf(MY to removal, MY to shown(Add(back), ConflictHalf.Other))) shouldBe
                whole
        }

        // The model keeps each field's value with who wrote it and when, as the server does; no window of a log.
        test("random writes of three people: the other side is what my edit replaced on the server unseen") {
            var found = 0
            checkAll(1000, Arb.long()) { seed ->
                val rnd = Random(seed)
                var item = SAW
                val writers = mutableMapOf<ItemField, Pair<String?, Int>>()
                val log = mutableListOf<Pair<String?, HistoryEntry>>()
                val states = mutableListOf(item)
                repeat(rnd.nextInt(1, 6)) {
                    val next = ItemFields("ABC".random(rnd).toString(), listOf(null, 1979).random(rnd))
                    val change = Edit(item, next)
                    val uid = listOf(HER, BO, MY).random(rnd)
                    log += uid to HistoryEntry("$it", at(it + 1), "item", change)
                    change.fields.forEach { field -> writers[field] = uid to it + 1 }
                    item = next
                    states += item
                }
                val seen = rnd.nextInt(states.size)
                val edit = Edit(states[seen], ItemFields("ABC".random(rnd).toString(), listOf(null, 1979).random(rnd)))
                val write = HistoryEntry("w", at(9), "item", edit, base = at(seen))
                val side = Conflicts.otherSide(write, log.shuffled(rnd).sortedBy { it.second.at } + (MY to write))
                val lost = edit.fields.filter { item[it] != edit.before[it] && item[it] != edit.after[it] }.toSet()
                side?.changed.orEmpty() shouldBe lost
                side?.by.orEmpty() shouldBe lost.mapNotNull { writers.getValue(it).first }.toSet()
                lost.forEach { side!!.fields[it] shouldBe item[it] }
                if (lost.isNotEmpty()) found++
            }
            found shouldBeGreaterThan 100
        }
    })
