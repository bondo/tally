package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveAtLeastSize
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M3-30 SYNC-04.1 SYNC-04.3

private const val ME = "me"
private const val MILK = "Milk"

/** Each a name, and under it a [TapCase]: its history => what Undo all shows | where Redo all ends. */
private const val CASES = """
H5: two late Undos of my phones leave two renames that would show Milk and Rye in turn (#1909)
  1 Milk>Rye; 2 Rye>Tea; 1 Rye>Milk U2; 2 Tea>Rye U3; 5 Rye>Cola; 1 Milk>Mine; 5 Cola>Rye U6; 8 Rye>Milk; 8 Rye>Oat; 8 Milk>Rye U9 => Milk, Rye, Milk | Milk
H5: the same with phones that never saw each other
  1 Milk>Rye; 1 Milk>Tea; 1 Rye>Tea; 1 Tea>Rye; 1 Tea>Rye U4; 1 Rye>Tea U5; 1 Rye>Milk => Tea, Rye, Milk | Milk
H5: the Undo of an older rename of mine gives the newer steps no second turn, nor does its Redo
  1 Milk>Butter; 2 Butter>Rye; 3 Rye>Tea; 2 Rye>Butter U3; 3 Tea>Rye U4; 6 Rye>Cola; 2 Butter>Mine; 6 Cola>Rye U7; 9 Rye>Butter; 9 Rye>Oat; 9 Butter>Rye U10; 12 Rye>Last => Rye, Butter, Rye, Butter, Milk | Last
H5: the same with an older year
  1 Milk>Milk/1980; 2 Milk>Rye; 3 Rye>Tea; 2 Rye>Milk U3; 3 Tea>Rye U4; 6 Rye>Cola; 2 Milk>Mine; 6 Cola>Rye U7; 9 Rye>Milk; 9 Rye>Oat; 9 Milk>Rye U10; 12 Rye>Last => Rye/1980, Milk/1980, Rye/1980, Milk/1980, Milk | Last/1980
H5: only Redo would put on two of my renames in turn
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Tea; 1 Mine>Milk; 1 Milk>Mine U5; 1 Mine>Milk U3 => Tea, Mine, Rye, Milk | Mine
H5: the same over her name
  Anna Milk>Oat; 1 Milk>Rye; 3 Rye>Tea; 1 Rye>Milk; 1 Milk>Rye U5; 1 Rye>Milk U3 => Tea, Rye, Oat, Milk | Rye
H5: two Undos of one rename wrote the same: each is put on again, and all ends the same each time
  1 Milk>Rye; 1 Milk>Mine; 1 Rye>Milk; 1 Mine>Milk U3; 1 Milk>Mine R3; 1 Mine>Milk U3 => Rye, Milk | Milk
H5: my other phone redoes a rename over the one that I made on her name: undoing all shows hers, then the old one
  Anna Milk>Rice/1970; 1 Milk>Mine/1980; 2 Rice/1970>Rye/1980; 1 Mine/1980>Milk U3; 5 Milk>Rye/1980 R3 => Rice/1970, Milk | Rye/1980
H5: my other phone shows her name once more, without having seen that I had taken that off: Undo takes it off again
  Anna Milk>Oat; 1 Milk>Rye; 1 Milk>Mine; 4 Mine>Rye U4 Other; 4 Rye>Oat U3 Other; 6 Oat>Rye R3 Other; 7 Rye>Oat U3 Other; 7 Oat>Milk U3 Before; 6 Rye>Oat U3 Other => Milk | Mine
H5: my other phone undoes a rename once more, and in between mine showed an older name: Undo shows that again
  1 Milk>Oat; 1 Milk>Mine; 1 Oat>Milk U2; 4 Milk>Oat R2; 5 Oat>Milk; 4 Oat>Milk U2; 7 Milk>Oat U6; 7 Oat>Milk U3 Other; 5 Milk>Oat U6 => Milk | Oat
H5: after a Redo, Undo shows again what it had shown before that
  1 Milk>Rye; 1 Milk>Mine; 1 Milk>Rye; 1 Mine>Rye U3 Other; 1 Rye>Mine R3 Other => Rye, Milk | Rye
H5: an Undo of mine that showed what was left of my other version is not someone else's
  1 Milk>Tea; 2 Tea>Milk; 3 Milk>Rye; 3 Milk>Tea; 3 Rye>Tea; 3 Tea>Rye; 3 Tea>Rye U6; 3 Rye>Tea U7; 3 Rye>Milk => Tea, Rye, Milk, Tea, Milk | Milk
H5: a step counts from when it last wrote its value, not from the first time
  1 Milk>Rye; 2 Rye>Tea; 1 Rye>Milk U2; 2 Tea>Rye U3; 5 Rye>Cola; 1 Milk>Mine; 5 Cola>Rye U6; 8 Rye>Milk; 8 Rye>Oat; 8 Milk>Rye U9; 1 Milk>Soy; 1 Soy>Milk U12 => Rye, Milk, Rye, Milk | Soy
"""

internal val stepsRunOutHistories = CASES.trim().lines().chunked(2) { (_, case) -> case.trim().substringBefore(" => ") }

/** How many entries, and taps, another item has before a history, and the numbers of the entries in the text of one. */
private const val OLDER = 8
private val NUMBER = Regex("(?<=^|; |[UR])\\d+")

/** [history] with [count] entries before it. */
private fun after(
    count: Int,
    history: String,
) = history.replace(NUMBER) { "${it.value.toInt() + count}" }

/** Undo all, Redo all, and both once more; each must end. [seen]: as in [World.tap], null: online. */
private fun World.runsOut(seen: Int?) {
    withClue("offline since $seen: $mine $annas") {
        repeat(4) { turn -> untilOff { tap(undo = turn % 2 == 0, seen = seen ?: clock) } }
    }
}

/** Undo and Redo end, also in the histories of two phones in which two steps wrote over each other for ever. */
class StepsRunOutTest :
    FunSpec({
        for ((name, case) in CASES.trim().lines().chunked(2)) {
            val (history, shown, mine) = case.trim().split(" => ", " | ")
            test(name) { TapCase(name, history, shown, mine).check() }
        }

        test("H5: nor is one that writes only the name where someone else wrote only the year") {
            val world = World()
            world.play("1 Milk>Rye/1970; Anna Rye/1970>Rye/1991; 2 Rye/1970>Tea/1970; 1 Rye/1970>Milk U2")
            world.play("2 Tea/1970>Rye/1970 U4; 6 Rye>Cola; 1 Milk>Mine; 6 Cola>Rye U7; 9 Rye>Milk")
            world.play("Anna Rye>Rye/1991; 9 Rye>Oat/1980; 9 Milk>Rye U10; 1 Milk>Soy/1970; 1 Soy/1970>Milk U14")
            val all = { undo: Boolean -> untilOff { world.tap(undo)?.let { world.text() } } }
            all(true).joinToString() shouldBe "Milk/1980, Rye/1991, Rye, Milk, Rye, Milk"
            all(false).last() shouldBe "Soy/1970"
        }

        // Not one of the CASES: a second Undo all ends on Rye.
        test("H5: nor is one that writes a name of mine where someone else had written an older one") {
            val world = World()
            world.play("Anna Milk>Oat; 1 Milk>Rye; 1 Milk>Tea; 1 Rye>Tea; 1 Tea>Rye; 1 Tea>Rye U5; 1 Rye>Tea U6")
            world.play("1 Rye>Milk")
            val shown = untilOff { world.tap()?.let { world.text() } }
            shown.joinToString() shouldBe "Tea, Rye, Oat, Milk"
        }

        // Undo of the rename had shown her first year, and she came back to it: there is nothing new of hers.
        test("H5: nor is one where she ended on the year that I had seen") {
            val world = World()
            world.play("Anna Milk>Milk/1991; 2 Milk/1991>Rye/1991; 2 Milk/1991>Tea/1991; 2 Rye/1991>Tea/1991")
            world.play("2 Tea/1991>Rye/1991; 2 Tea/1991>Rye/1991 U5; 2 Rye/1991>Tea/1991 U6; Anna Tea/1991>Tea/1992")
            world.play("Anna Tea/1992>Tea/1991; 2 Rye/1991>Milk/1970")
            val shown = untilOff { world.tap()?.let { world.text() } }
            shown.joinToString() shouldBe "Tea/1970, Tea/1991, Rye/1991, Milk/1991"
        }

        test("H5: what I did to other items before gives no step a second turn: each tap there is one tap more") {
            for (history in stepsRunOutHistories) {
                val all = { world: World, undo: Boolean -> untilOff { world.tap(undo)?.let { world.text() } } }
                val alone = World().play(history).let { listOf(all(it, true), all(it, false)) }
                val world = World(MILK, "Bread")
                repeat(OLDER - 2) { world.by(ME, "Bread", HistoryChange.SetHave(have = it % 2 == 0)) }
                // Anna's name, which my rename replaced unseen: Undo shows it, so that rename has two steps.
                world.by("anna", "Bread", HistoryChange.Edit(ItemFields("Bread"), ItemFields("Rolls")))
                val mine = HistoryChange.Edit(ItemFields("Bread"), ItemFields("Buns"))
                world.by(ME, "Bread", mine, seen = world.clock - 1)
                world.play(after(OLDER, history))
                withClue(history) {
                    val end = List(OLDER) { alone.first().lastOrNull() ?: world.text() }
                    all(world, true) shouldBe alone.first() + end
                    all(world, false) shouldBe end + alone.last()
                }
            }
        }

        test("H5: Undo and Redo end offline too, where no tap has seen the one before it") {
            stepsRunOutHistories shouldHaveAtLeastSize 8
            for (history in stepsRunOutHistories) {
                val world = World().play(history)
                world.runsOut(seen = world.clock)
            }
        }
    })

/** Every name in the [CASES], as an older change can matter just because it wrote one of those. */
private val NAMES = listOf(MILK, "Rye", "Mine", "Oat", "Tea", "Cola", "Soy", "Butter", "Last")

/** Some names, years and ticks that I gave Milk one after the other, each seen, back to how it was at the end. */
private fun olderChanges(rnd: Random): List<String> {
    val milk = Triple(MILK, "", "")
    val items =
        generateSequence(milk) { (name, year, tick) ->
            when (rnd.nextInt(3)) {
                0 -> Triple(NAMES.random(rnd), year, tick)
                1 -> Triple(name, listOf("", "/1970", "/1980").random(rnd), tick)
                else -> Triple(name, year, if (tick == "") "+" else "")
            }
        }.take(rnd.nextInt(1, 5)).toList()
    // One write does not do both the tick and the rest.
    val all = (items + items.last().copy(third = "") + milk).map { (name, year, tick) -> name + year + tick }
    return all.zipWithNext().filter { (from, to) -> from != to }.mapIndexed { at, (from, to) -> "${at + 1} $from>$to" }
}

/** Apart, so that PIT runs the quick tests above on a mutant without these random histories (#1770). */
class StepsRunOutRandomTest :
    FunSpec({
        // Of plain random histories fewer than one in ten thousand has such steps, so these start with one that has.
        test("random: Undo all and Redo all end, whatever my phones and Anna do after such a history") {
            checkAll(1500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val world = twoPhones(rnd, World().play(stepsRunOutHistories.random(rnd)), times = rnd.nextInt(6))
                world.runsOut(seen = world.clock.takeIf { rnd.nextBoolean() })
            }
        }

        test("random: with older and newer changes, all seen, Undo all and Redo all end on the first and the last") {
            val mine = stepsRunOutHistories.filter { "Anna" !in it }
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val older = olderChanges(rnd)
                val world = World().play((older + after(older.size, mine.random(rnd))).joinToString("; "))
                world.play("${world.clock} ${world.text()}>Newest")
                val end = world.state()
                val seen = world.clock.takeIf { rnd.nextBoolean() } // null: online
                withClue("offline since $seen: ${world.mine}") {
                    untilOff { world.tap(seen = seen ?: world.clock) }
                    world.state() shouldBe World().state()
                    untilOff { world.tap(undo = false, seen = seen ?: world.clock) }
                    world.state() shouldBe end
                }
            }
        }
    })
