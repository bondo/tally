package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M3-11.1.3.1.3 SYNC-04.1 SYNC-04.3

private const val MILK = "Milk"

/** Each a name, and under it a [TapCase]: its history => what Undo all shows | where Redo all ends. */
private const val CASES = """
H5: a late Undo of my other phone puts back the name that I had undone: one Undo takes it off
  1 Milk>Rye; 2 Rye>Tea; 1 Rye>Milk U2; 2 Tea>Rye U3 => Milk | Tea
H5: I undo a rename that my other phone had built on, and it had put the old name back: undoing all ends there
  1 Milk>Rye; 2 Rye>Tea; 2 Tea>Milk; 1 Rye>Milk U2 => Tea, Rye, Milk | Rye
H5: I put the old name back and undo that, without having seen that my rename was undone
  1 Milk>Rye; 2 Rye>Milk U2; 1 Rye>Milk; 1 Milk>Rye U4 => Milk | Milk
H5: my other phone showed the older of two renames, then mine undoes the newer one: both go each time
  1 Milk>Rye; 1 Milk>Tea; 3 Tea>Rye U3 Other; 1 Tea>Milk U3 => Milk | Tea
H5: the same late Undo in an item that I added: the name that was put back goes first, then the add
  1 ->Milk; 2 Milk>Tea; 3 Tea>Rye; 2 Tea>Milk U3; 3 Rye>Tea U4 => Milk, - | Rye
H4: the same with a name and a year, and she renames it after that: only my year goes
  1 Milk>Rye/1980; 2 Rye/1980>Oat; 2 Rye/1980>Milk U2; 3 Oat>Rye/1980 U3; Anna Rye/1980>Soy/1980 => Soy | Soy/1980
H5: a name written twice and the old one in between, both newer ones undone: redone, each has its step
  1 Milk>Rye; 1 Rye>Milk; 1 Milk>Rye; 1 Milk>Rye U3; 1 Rye>Milk U4 => Milk | Milk
H5: the same with a year on the second
  1 Milk>A; 1 A>Milk; 1 Milk>A/1980; 4 A/1980>Milk U4; 4 Milk>A U3; 1 A/1980>Milk U4 => Milk | Milk/1980
H5: I undid my first rename and the removal: my other phone's rename is shown, and the first one does not stay
  1 Milk>Rye; 2 Rye>Mine; 2 Rye>-; 2 ->Rye U4; 2 Rye>Milk U2 => Mine, Rye, Milk | -
H5: two renames beside a removal that was undone: the year does not stay
  1 Milk>Rye/1970; 1 Milk>Rye/1980; 1 Rye/1970>-; 1 ->Rye/1970 U4; 1 Rye/1980>Milk U3 => Milk/1970, Milk | -
H4: I undid my add of an item that she had ticked: her tick stays, not my name
  1 ->Milk; 2 Milk>Tea; 2 Tea>Milk U3; Anna Milk>Milk+; 3 Tea>-; 3 ->Tea U6; 4 Milk>- U2 => Tea, Tea+, Milk+ | -
H5: I removed what I added, and my other phone redid the add: undoing all takes it off
  1 ->Milk; 2 Milk>Rye; 2 Rye>-; 2 ->Milk R2; 2 Rye>Milk U3; 2 Milk>Rye R3; 2 Rye>- R4 => -, Rye, Milk, - | -
H5: both my phones wrote the same name after a Redo of the add, and one removed the item
  1 ->Milk; 2 Milk>C; 2 C>B; 2 B>C U4; 2 Milk>- U2; 2 ->Milk R2; 2 Milk>C; 2 C>B R4; 2 C>- => B, C, Milk, Milk, - | -
H5: an Undo put back a name from before my Redo of the add, and no change of mine is left
  1 ->Milk; 2 Milk>Rye; 2 Milk>Rye; 2 Rye>Oat; 5 Oat>Milk; 5 Milk>Tea; 2 Milk>- U2; 2 ->Milk R2; 5 Tea>Milk U7; 10 Milk>Oat U6 => Milk, - | Oat
H5: the same with more renames since
  1 ->Milk; 2 Milk>Oat; 2 Milk>Rye; 2 Oat>Milk U3; 2 Milk>- U2; 2 ->Milk R2; 2 Rye>Oat; 2 Milk>Oat R3; 2 Oat>Rye U8; 2 Rye>Tea; 2 Oat>Milk => Tea, Rye, Milk, Milk, Oat, Milk, - | Milk
H5: a name that was put back after a Redo of the add does not keep the add from being undone
  1 ->Milk; 2 Milk>Rye; 3 Rye>Mine; 3 Rye>Milk U3; 3 Milk>- U2; 3 ->Milk R2; 4 Mine>Rye U4; 3 Milk>Milk/1970; 8 Rye>Cola/1980 => Cola/1970, Rye/1970, Rye, Milk, - | Cola/1980
H5: the same with a rename that only the Undo of it names
  1 ->Milk; 2 Milk>- U2; 2 ->Milk R2; 2 B>Milk; 2 Milk>B U5; 2 B>Milk; 2 Milk>B; 2 Milk>B U7 => Milk, - | Milk
H5: two steps that write over each other end all the same
  1 Milk>B; 1 Milk>A/1980; 1 B>Milk/1980; 1 Milk/1980>B/1980; 1 A/1980>Milk U3 => Milk, B, Milk | B/1980
H5: both my phones undid a rename of their own, over two that were undone: Undo all after a Redo all ends on the old name
  1 Milk>Rye/1980; 1 Milk>Tea/1980; 1 Tea/1980>Milk U3; 1 Rye/1980>Tea; 5 Tea>Rye; 1 Tea>Rye/1980 U5; 1 Rye/1980>Milk U2 => Milk | Rye
H5: my removal is undone, then two renames and an Undo of the older one: no undone name stays
  1 Milk>Rye; 1 Rye>Mine; 1 Milk>-; 4 ->Mine U4; 4 Mine>Tea; 6 Tea>Rye; 6 Tea>Mine U6 => Rye, Tea, Tea, Milk | Tea
H5: both my phones wrote the same name twice: the first undoing all ends on the old name too
  1 Milk>Rye; 1 Milk>Rye; 1 Rye>Tea; 4 Tea>Rye; 4 Tea>Rye U4; 6 Rye>Tea; 6 Tea>Milk; 6 Rye>Milk U2 => Tea, Rye, Tea, Milk | Rye
H5: a name and a year were put back, both go
  1 Milk>A/1980; 2 A/1980>B; 1 A/1980>Milk U2; 2 B>A/1980 U3 => Milk | B/1980
H5: I had added a year to a name that was undone, and undo that
  1 Milk>A; 2 A>Milk U2; 1 A>Milk/1980; 1 Milk/1980>A U4 => Milk | Milk/1980
"""

/** A phone that is offline from the start: some new names and years, with Undos and Redos in between. */
private fun renames(rnd: Random): World {
    val phone = World()
    repeat(rnd.nextInt(1, 6)) {
        val now = phone.values(MILK).fields
        val next = ItemFields(listOf("A", "B", MILK).random(rnd), listOf(null, 1979).random(rnd))
        if (next == now || rnd.nextBoolean()) phone.tap(rnd.nextInt(3) > 0) else phone.offline(Edit(now, next))
    }
    return phone
}

/** What late Undos of mine put back, though no change of mine has it any more, is taken back too. */
class LeftOverStepTest :
    FunSpec({
        for ((name, case) in CASES.trim().lines().chunked(2)) {
            val (history, shown, mine) = case.trim().split(" => ", " | ")
            test(name) { TapCase(name, history, shown, mine).check() }
        }

        test("random: two phones offline from the start, only I write: Undo all ends on the old name and year") {
            checkAll(1000, Arb.long()) { seed ->
                val (rnd, world) = Random(seed) to World()
                world.land(List(2) { renames(rnd) }, rnd)
                withClue("${world.mine}") {
                    val ends = List(4) { world.all(undo = it % 2 == 0).let { world.text() } }
                    ends shouldBe listOf(MILK, ends[1], MILK, ends[1])
                }
            }
        }
    })
