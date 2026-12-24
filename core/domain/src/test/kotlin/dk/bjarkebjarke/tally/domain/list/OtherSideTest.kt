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
private val SOY = ItemFields("Soy milk")
private val OAT_1979 = OAT.copy(releaseYear = 1979)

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

private fun ItemFields.item(have: Boolean = false) = ItemValues(this, have, createdAt = null)

private fun entry(
    uid: String?,
    n: Int,
    change: HistoryChange,
) = uid to HistoryEntry("$n", at(n), "item", change)

/** My Undo of [of], confirmed at [n], that showed the other version as [change]; my phone had seen all up to [seen]. */
private fun showed(
    change: HistoryChange,
    half: ConflictHalf? = ConflictHalf.Other,
    of: String = "5",
    seen: Int? = null,
    n: Int = 9,
) = MY to HistoryEntry("$n", at(n), "item", change, undoes = of, base = seen?.let(::at), half = half)

/** What my entry 5 in [log] replaced unseen. */
private fun find(vararg log: Pair<String?, HistoryEntry>) =
    Conflicts.otherSide(log.first { it.second.id == "5" }.second, log.toList())

class OtherSideTest :
    FunSpec({
        val hers = HER to Edit(SAW, OAT)
        val mine = MY to Edit(SAW, SKIMMED)
        val oat = OtherSide(OAT, NAME, by = setOf(HER))
        val edit = entry(MY, 5, mine.second)
        val removed = entry(MY, 5, Remove(SAW.item(), mine = false))
        val late = { change: HistoryChange -> MY to undoes(entry(MY, 5, change).second) }

        test("her name that my edit replaced unseen is the other side, unless my phone had seen it") {
            replaced(hers, mine) shouldBe oat
            replaced(hers, mine, seen = null) shouldBe oat
            replaced(hers, mine, seen = 1) shouldBe null
            replaced(hers, HER to Edit(OAT, SOY), mine, seen = 1)?.fields?.name shouldBe "Soy milk"
            replaced(mine) shouldBe null
        }

        // Milk, my Skimmed, then her Oat milk without an entry: my next edit replaced that, seen or unseen.
        test("a write without an entry (an older app version) is not a conflict") {
            replaced(mine, MY to Edit(OAT, SOY), seen = 1) shouldBe null
            replaced(mine, MY to Edit(SKIMMED, SOY), seen = 1) shouldBe null
        }

        test("the last value before my edit counts, by whoever wrote it, and only one other than I saw and wrote") {
            replaced(hers, BO to Edit(OAT, SOY), mine) shouldBe
                OtherSide(SOY, NAME, by = setOf(BO))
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
            val year = BO to Edit(OAT, OAT_1979)
            replaced(hers, year, mine)?.by shouldBe setOf(HER)
            replaced(hers, year, MY to Edit(SAW, ItemFields("Skimmed", 1980)))?.by shouldBe setOf(HER, BO)
            // She had not seen his name when she set the year: the name stays.
            replaced(BO to Edit(SAW, OAT), HER to Edit(SAW, SAW.copy(releaseYear = 1979)), mine) shouldBe
                OtherSide(OAT_1979, NAME, by = setOf(BO))
            // A tick cannot conflict, and who ticked wrote no name (H3).
            replaced(BO to SetHave(true), mine) shouldBe null
            replaced(hers, BO to SetHave(true), mine) shouldBe oat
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
                replaced(mine, MY to Edit(SKIMMED, OAT), undo, seen = 1, names = names) shouldBe
                    OtherSide(OAT, NAME, mine = NAME)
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
            replaced(BO to SetHave(false), MY to Remove(seen.copy(have = true), mine = false)) shouldBe
                OtherSide(SAW, emptySet(), have = false, by = setOf(BO))
            replaced(hers, HER to Edit(OAT, SAW), removal) shouldBe null
            // Once one field of hers counts all do, as the item comes back as a whole.
            val back = HER to Edit(OAT_1979, OAT)
            replaced(HER to Edit(SAW, OAT_1979), back, removal)?.changed shouldBe
                setOf(ItemField.Name, ItemField.ReleaseYear)
            // Bo removed it and put it back with another name.
            val restored = BO to Add(ItemValues(OAT, have = true, createdAt = at(0)))
            replaced(BO to Remove(seen, mine = false), restored, removal) shouldBe
                OtherSide(OAT, ItemField.entries.toSet(), have = true, by = setOf(BO))
            replaced(hers, MY to Add(seen)) shouldBe null
            replaced(tick, MY to SetHave(true)) shouldBe null
            // My other phone's name alone does not make a value of hers count that is as I saw it.
            val year = SAW.copy(releaseYear = 1979)
            replaced(HER to Edit(SAW, year), HER to Edit(year, SAW), MY to Edit(SAW, OAT), removal) shouldBe
                OtherSide(OAT, NAME, mine = NAME)
            replaced(MY to Edit(SAW, OAT), HER to Edit(OAT, OAT_1979), removal) shouldBe
                OtherSide(OAT_1979, NAME + ItemField.ReleaseYear, mine = NAME, by = setOf(HER))
        }

        test("before the server confirmed my edit, all that it holds comes before it; what came later never counts") {
            val her = HER to HistoryEntry("1", at(5), "item", hers.second)
            val sending = HistoryEntry("2", null, "item", mine.second, base = at(4))
            Conflicts.otherSide(sending, listOf(her, MY to sending)) shouldBe oat
            Conflicts.otherSide(sending, listOf(MY to sending, her)) shouldBe null
            Conflicts.otherSide(sending.copy(), listOf(MY to sending, her)) shouldBe null // read again: another object
            Conflicts.otherSide(sending, listOf(her.first to her.second.copy(id = "2"), MY to sending)) shouldBe oat
            // Nor has my phone seen on the server what is not confirmed there, whatever the base.
            val sent = MY to sending.copy(id = "1")
            Conflicts.otherSide(sending.copy(base = at(9)), listOf(sent, MY to sending)) shouldBe
                OtherSide(SKIMMED, emptySet(), mine = NAME)
        }

        // M3.md H9: a log goes when its writer leaves.
        test("their logs are gone, all or in part: my Undo that showed their version says what it was") {
            val undo = Edit(SKIMMED, OAT)
            find(edit, showed(undo)) shouldBe OtherSide(OAT, NAME)
            find(edit, showed(undo, ConflictHalf.Before)) shouldBe null
            find(edit, showed(undo, half = null)) shouldBe null
            find(edit, showed(undo, of = "4")) shouldBe null
            val redo = MY to showed(Edit(OAT, SKIMMED)).second.copy(undoes = null, redoes = "5")
            find(edit, showed(undo, n = 8), redo) shouldBe OtherSide(OAT, NAME)
            // My late Undo landed on her name, the same as the one it took back.
            find(late(Edit(SKIMMED, SAW)), showed(Edit(SAW, SKIMMED))) shouldBe OtherSide(SKIMMED, NAME)
            find(late(Remove(SKIMMED.item(), mine = false)), showed(Add(SKIMMED.item()))) shouldBe
                OtherSide(SKIMMED, ItemField.entries.toSet())
            val (was, now) = ItemFields("Skimmed", 1980) to ItemFields("Skimmed", 1979)
            find(entry(BO, 2, Edit(was, now)), late(Edit(was, SAW)), showed(Edit(SAW, now), seen = 5)) shouldBe
                OtherSide(now, NAME + ItemField.ReleaseYear, by = setOf(BO))

            // Hers with the name is gone, Bo's with the year is there.
            find(entry(BO, 2, Edit(OAT, OAT_1979)), entry(MY, 5, Edit(SAW, was)), showed(Edit(was, OAT_1979))) shouldBe
                OtherSide(OAT_1979, NAME + ItemField.ReleaseYear, by = setOf(BO))

            // The check comes back too: with the item, or alone after an Undo made before I saw it.
            find(removed, showed(Add(SAW.item(have = true)))) shouldBe OtherSide(SAW, emptySet(), have = true)
            find(removed, showed(Add(OAT.item()))) shouldBe OtherSide(OAT, NAME)
            find(removed, showed(SetHave(true))) shouldBe OtherSide(SAW, emptySet(), have = true)
            // Their logs are there: they count, also when my Undo showed an earlier name that was gone again.
            val (oat, milk) = entry(HER, 1, hers.second) to entry(HER, 2, Edit(OAT, SAW))
            for (write in listOf(edit, removed)) {
                val early = if (write == edit) undo else Add(OAT.item())
                find(oat, milk, write, showed(early))?.run { fields.name to by } shouldBe ("Milk" to setOf(HER))
            }
            find(oat, milk, edit, showed(undo, seen = 1, n = 8), showed(Edit(OAT, SAW), seen = 8)) shouldBe
                OtherSide(SAW, NAME, by = setOf(HER))
            find(oat, entry(HER, 2, Edit(OAT, SKIMMED)), edit, showed(undo, seen = 1)) shouldBe
                OtherSide(SKIMMED, NAME, by = setOf(HER))
        }

        test("a part of their logs is gone: what my Undo showed counts over what it had seen, not over later ones") {
            val undo = showed(Edit(SKIMMED, OAT), seen = 5)
            find(entry(BO, 1, Edit(SAW, SOY)), edit, undo) shouldBe OtherSide(OAT, NAME)
            find(entry(MY, 1, Edit(SAW, SOY)), entry(MY, 5, Edit(SOY, SKIMMED)), undo) shouldBe OtherSide(OAT, NAME)
            // Bo wrote it too, but not last: whose it was is gone.
            find(entry(BO, 1, Edit(SAW, OAT)), entry(BO, 2, Edit(OAT, SOY)), edit, undo) shouldBe OtherSide(OAT, NAME)
            find(entry(BO, 1, Edit(SAW, SOY)), removed, showed(Add(OAT.item()), seen = 5)) shouldBe OtherSide(OAT, NAME)
            // Its phone had seen only Bo's name, or hers is there still.
            val early = showed(Edit(SKIMMED, OAT), seen = 1)
            val soy = entry(HER, 2, Edit(OAT, SOY))
            find(entry(BO, 1, Edit(SAW, OAT)), soy, edit, early) shouldBe OtherSide(SOY, NAME, by = setOf(HER))
            find(soy, edit, early) shouldBe OtherSide(SOY, NAME, by = setOf(HER))
        }

        test("of two Undos that showed their version the last one counts, field by field") {
            val early = showed(Edit(SKIMMED, OAT), seen = 1, n = 8)
            find(edit, early, showed(Edit(SAW, SOY), seen = 8)) shouldBe OtherSide(SOY, NAME)
            val year = showed(Edit(OAT, OAT_1979), seen = 8)
            find(entry(MY, 5, Edit(SAW, ItemFields("Skimmed", 1980))), early, year) shouldBe
                OtherSide(OAT_1979, NAME + ItemField.ReleaseYear)
        }

        // R3-01 and S3-01 of #1423: which of my Undos counts, and who wrote the last value.
        test("a name like mine or like the one I saw counts once any Undo of mine wrote over it, whoever wrote it") {
            val her = entry(HER, 1, hers.second)
            val w = ItemFields("Skimmed", 1980)
            val both = NAME + ItemField.ReleaseYear
            // Only my later Undo still says it, or my other phone wrote it.
            find(edit, showed(Edit(SKIMMED, OAT), seen = 1, n = 8), showed(Edit(OAT, SKIMMED), seen = 8)) shouldBe
                OtherSide(SKIMMED, NAME)
            find(her, entry(MY, 2, Edit(OAT, SKIMMED)), edit, showed(Edit(SKIMMED, OAT), seen = 1)) shouldBe
                OtherSide(SKIMMED, NAME, mine = NAME)
            // Two Undos, and only the first wrote the name.
            find(
                entry(HER, 1, Edit(SAW, OAT_1979)),
                entry(HER, 2, Edit(OAT_1979, w.copy(releaseYear = 1979))),
                entry(MY, 5, Edit(SAW, w)),
                showed(Edit(w, OAT.copy(releaseYear = 1980)), seen = 1, n = 8),
                showed(Edit(OAT.copy(releaseYear = 1980), OAT_1979), seen = 8),
            ) shouldBe OtherSide(w.copy(releaseYear = 1979), both, by = setOf(HER))
            // Only the second did: over the name I wrote, and over the one I saw.
            val year = SAW.copy(releaseYear = 1979)
            for (last in listOf(SKIMMED, SAW)) {
                find(
                    entry(HER, 1, Edit(SAW, year)),
                    entry(HER, 2, Edit(year, OAT_1979)),
                    entry(HER, 3, Edit(OAT_1979, last.copy(releaseYear = 1979))),
                    entry(MY, 5, Edit(SAW, w)),
                    showed(Edit(w, w.copy(releaseYear = 1979)), seen = 1, n = 8),
                    showed(Edit(SKIMMED, OAT), seen = 2),
                ) shouldBe OtherSide(last.copy(releaseYear = 1979), both, by = setOf(HER))
            }
            // A field that my Undo wrote as I saw it at first.
            find(
                entry(HER, 1, Edit(SKIMMED, OAT)),
                entry(HER, 2, Edit(OAT, SKIMMED)),
                entry(HER, 3, Edit(SKIMMED, SAW)),
                late(Edit(SKIMMED, SAW)),
                showed(Edit(SAW, SKIMMED), seen = 2),
            ) shouldBe OtherSide(SAW, NAME, by = setOf(HER))
        }

        test("while their logs are there, my Undo that showed their version changes nothing") {
            val theirs = arrayOf(entry(HER, 1, Edit(SAW, OAT_1979)), entry(HER, 2, Edit(OAT_1979, OAT)))
            val both = entry(MY, 5, Edit(SAW, ItemFields("Skimmed", 1980)))
            find(*theirs, both) shouldBe oat
            find(*theirs, both, showed(Edit(SKIMMED, OAT), seen = 5)) shouldBe oat
            // After a removal the Undo brings the whole item back; the removal may be a late Undo.
            val tick = entry(BO, 3, SetHave(true))
            for (removal in listOf(removed, late(removed.second.change))) {
                find(entry(HER, 1, hers.second), tick, removal, showed(Add(OAT.item(have = true)), seen = 5)) shouldBe
                    OtherSide(OAT, NAME, have = true, by = setOf(HER, BO))
            }
            val back = entry(HER, 2, Edit(OAT, SAW))
            find(entry(HER, 1, hers.second), back, tick, removed, showed(Add(SAW.item(have = true)), seen = 5)) shouldBe
                OtherSide(SAW, emptySet(), have = true, by = setOf(BO))
        }

        test("an Undo of someone else that names an id like that of my entry shows nothing") {
            find(edit, HER to showed(Edit(SKIMMED, OAT)).second) shouldBe null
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
                // My Undo that shows it changes nothing, and still says it when one of their logs is gone.
                val undo = Edit(edit.after, edit.after.with(lost, item))
                val showed =
                    MY to HistoryEntry("z", at(10), "item", undo, undoes = "w", base = at(9), half = ConflictHalf.Other)
                if (lost.isNotEmpty()) Conflicts.otherSide(write, log + (MY to write) + showed) shouldBe side
                for (gone in listOf(HER, BO)) {
                    val left = log.filter { it.first != gone } + (MY to write) + showed
                    lost.forEach { Conflicts.otherSide(write, left)!!.fields[it] shouldBe item[it] }
                }
                if (lost.isNotEmpty()) found++
            }
            found shouldBeGreaterThan 100
        }
    })
