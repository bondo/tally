package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ItemChange.Create
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import dk.bjarkebjarke.tally.domain.list.ListDenial.Classify
import dk.bjarkebjarke.tally.domain.list.ListDenial.Dropped
import dk.bjarkebjarke.tally.domain.list.ListDenial.Held
import dk.bjarkebjarke.tally.domain.list.ListDenial.Lost
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-128.4 SYNC-02.6
// trace: M2-128.4.2
// trace: M2-321.1 ITEM-06.3

private const val RUNS = 2000

/**
 * The property's steps, [weight]ed to changes made and denied, so that the runs reach a hold of several of them. [Gone]
 * and [Lost] end a list for the rest of its run, so they are rare.
 */
private enum class Step(
    val weight: Int,
) {
    Made(8),
    Denied(10),
    CreateDenied(6),
    Back(4),
    Gone(1),
    Lost(1),
}

private val steps = Arb.element(Step.entries.flatMap { step -> List(step.weight) { step } })

/** What holds the denied item changes of a new list while the list's own create is denied (M2-128.4). */
class DeniedListsTest :
    FunSpec({
        test("item changes denied while their list's create is denied are held and given back once, in order") {
            val lists = DeniedLists<String>()
            (1L..5L).forEach(lists::changed)
            lists.changeDenied("l", 1, "before") shouldBe Classify
            lists.createDenied("l")
            lists.changeDenied("l", 3, "tick") shouldBe Held
            lists.changeDenied("m", 4, "other list") shouldBe Classify
            lists.createDenied("l") // the resend's denial: still held
            lists.changeDenied("l", 2, "add") shouldBe Held
            lists.back("m") shouldBe emptyList()
            lists.back("l") shouldBe listOf("add", "tick")
            lists.back("l") shouldBe emptyList()
            lists.changeDenied("l", 5, "after") shouldBe Classify // the list is there: denied for a reason of its own
        }

        // R1-02 of #1393: "N changes could not be saved" can only count what it is told of.
        test("a lost create gives what it held to be told of, and tells of the changes made before the loss") {
            val lists = DeniedLists<String>()
            lists.changed(1)
            lists.createDenied("l")
            lists.changeDenied("l", 2, "tick") shouldBe Held
            lists.changeDenied("l", 1, "add") shouldBe Held
            lists.changed(3)
            lists.changed(2) // noted out of order
            lists.lost("l") shouldBe listOf("add", "tick")
            lists.lost("l") shouldBe emptyList()
            lists.changed(4)
            lists.changeDenied("l", 3, "late") shouldBe Lost
            lists.changeDenied("l", 4, "after the loss") shouldBe Classify
            lists.changeDenied("m", 3, "other list") shouldBe Classify
            lists.createDenied("l") // lost for good, also for a delete here since
            lists.gone("l")
            lists.changeDenied("l", 2, "late") shouldBe Lost
            lists.back("l") shouldBe emptyList()
            lists.changeDenied("l", 2, "late") shouldBe Lost
        }

        test("a list deleted here drops what was held and the changes made before the delete, told of by nothing") {
            val lists = DeniedLists<String>()
            lists.changed(1)
            lists.createDenied("l")
            lists.changeDenied("l", 1, "add") shouldBe Held
            lists.changed(2)
            lists.gone("l") shouldBe listOf("add") // for a tap on Undo that waits for it (M2-321.1)
            lists.gone("l") shouldBe emptyList()
            lists.changed(3)
            lists.changeDenied("l", 2, "tick") shouldBe Dropped
            lists.changeDenied("l", 3, "after the delete") shouldBe Classify
            lists.lost("l") shouldBe emptyList() // sent again before the delete, and refused
            lists.changeDenied("l", 2, "tick") shouldBe Dropped
            lists.back("l") shouldBe emptyList() // or let in
        }

        test("a create never denied holds nothing and cannot be lost") {
            val lists = DeniedLists<String>()
            lists.changed(1)
            lists.gone("l")
            lists.lost("l") shouldBe emptyList()
            lists.changeDenied("l", 1, "add") shouldBe Classify
            lists.back("l") shouldBe emptyList()
        }

        test("a denied create shows as held till it is answered for good, and only that of its own list") {
            val lists = DeniedLists<String>()
            lists.creates.value shouldBe emptyMap()
            lists.lost("l") // never denied
            lists.gone("l")
            lists.creates.value shouldBe emptyMap()
            listOf("found", "lost", "deleted", "waiting").forEach(lists::createDenied)
            lists.creates.value.values
                .toSet() shouldBe setOf(Held)
            lists.back("found")
            lists.lost("lost")
            lists.gone("deleted")
            lists.creates.value shouldBe mapOf("lost" to Lost, "deleted" to Dropped, "waiting" to Held)
            lists.createDenied("lost") // over for good
            lists.back("lost")
            lists.creates.value["lost"] shouldBe Lost
            lists.createDenied("found") // denied anew
            lists.creates.value["found"] shouldBe Held
        }

        // The whole path with the classes that follow a denial: a new list renamed, with an item added and ticked, all
        // offline, refused once and then let in under its last name.
        test("what a new list refused once gives back is sent again as any item refused once") {
            val add = Create("x", have = false)
            val tick = SetHave("x", true)
            val names = ListChanges()
            val record = ChangeRecord()
            val lists = DeniedLists<Pair<Long, ItemChange>>()
            val creates = DeniedCreates<ItemChange>()
            val new = ListChange("Food", ListKind.PLAIN)
            val made = names.note("l", new.name)
            val sent = listOf(add, tick).map { record.note("l", it).also(lists::changed) to it }
            creates.sent("l", "x", sent[0].first)
            creates.updateSent("l", sent[1].first, tick)
            names.note("l", "Groceries")

            names.createAnswered("l", denied = true)
            lists.createDenied("l")
            sent.forEach { lists.changeDenied("l", it.first, it) shouldBe Held }
            CountedWrites.after(names.classify("l", made, new, null), 1, editable = true) shouldBe AfterDenial.Resend
            names.again("l", new).name shouldBe "Groceries"

            lists.back("l") shouldBe sent // the resend landed: each is followed now, on the list as it is there
            creates.denied("l", "x", sent[0].first)
            creates.updateDenied("l", sent[1].first, tick, tick) shouldBe UpdateDenial.Held
            val batch = checkNotNull(CountedWrites.batch(add, null))
            val later = record.after("l", "x", sent[0].first)
            val kind = CountedWrites.classify(batch, ServerView.Readable(0, null), later)
            CountedWrites.after(kind, 1, editable = true) shouldBe AfterDenial.Resend
            creates.back("l", "x", sent[0].first) shouldBe listOf(tick to tick)
        }

        // R1-02 of #1393: what M2-128.4.1 tells of beside the list, on the view of a list that is not there.
        test("of what a lost list gives, an add still wanted is told of as not saved, not one deleted since") {
            val record = ChangeRecord()
            val lists = DeniedLists<Pair<Long, ItemChange>>()
            lists.createDenied("l")
            listOf(Create("x", false), Create("y", false), SetHave("x", true), ItemChange.Delete("y")).forEach {
                val number = record.note("l", it).also(lists::changed)
                lists.changeDenied("l", number, number to it) shouldBe Held
            }
            val adds = lists.lost("l").filter { it.second is Create }
            adds.map { (number, add) ->
                val batch = checkNotNull(CountedWrites.batch(add, null))
                CountedWrites.classify(batch, ServerView.Readable(0, null), record.after("l", add.itemId, number))
            } shouldBe listOf(DeniedWrite.Rejected, DeniedWrite.Superseded)
        }

        // Property: against the rule read off the steps so far, not off its state: a list's create counts as denied
        // from its denial to its give-back, and is over for good from a loss or a delete while denied; what was held
        // since that denial comes back or is told of, each change once, in the order made. Another list's steps never
        // matter.
        test("holds, gives back and drops as the steps of that list alone say") {
            var several = 0
            val answers = ListDenial.entries.associateWith { 0 }.toMutableMap()
            checkAll(RUNS, Arb.list(Arb.pair(steps, Arb.element("l", "m")), 1..60)) { run ->
                val lists = DeniedLists<Long>()
                val open = mapOf("l" to ArrayDeque<Long>(), "m" to ArrayDeque()) // made, not answered; the last first
                val held = mapOf("l" to sortedSetOf<Long>(), "m" to sortedSetOf())
                var number = 0L
                run.forEachIndexed { at, (step, list) ->
                    val over = run.take(at).indices.firstOrNull { ends(run[it], list) && denied(run, it) }
                    val denied = over == null && denied(run, at)
                    withClue("step $at of $run") {
                        when (step) {
                            Step.Made -> {
                                lists.changed(++number)
                                open.getValue(list).addFirst(number)
                            }

                            Step.Denied -> {
                                val change = open.getValue(list).removeFirstOrNull() ?: return@withClue
                                val madeBefore =
                                    over != null && change <= run.take(over).count { it.first == Step.Made }
                                val answer = lists.changeDenied(list, change, change)
                                answers.merge(answer, 1, Int::plus)
                                answer shouldBe
                                    when {
                                        denied -> Held.also { held.getValue(list) += change }
                                        madeBefore && run[over].first == Step.Lost -> Lost
                                        madeBefore -> Dropped
                                        else -> Classify
                                    }
                            }

                            Step.CreateDenied -> {
                                lists.createDenied(list)
                            }

                            Step.Back -> {
                                if (held.getValue(list).size > 1) several++
                                lists.back(list) shouldBe held.getValue(list).toList()
                                held.getValue(list).clear()
                            }

                            Step.Gone -> {
                                lists.gone(list) shouldBe held.getValue(list).toList()
                                held.getValue(list).clear()
                            }

                            Step.Lost -> {
                                lists.lost(list) shouldBe held.getValue(list).toList()
                                held.getValue(list).clear()
                            }
                        }
                        lists.creates.value[list] shouldBe created(run.take(at + 1), list)
                    }
                }
            }
            // Not missed by chance (R2-01 of #1393): in 200 executions the rarest of these came 345 times on average,
            // with a deviation of 26, and never under 278. Measure again when a step or a weight changes.
            withClue("$several times several changes were given back, answers $answers") {
                (minOf(several, answers.values.min()) > RUNS / 20) shouldBe true
            }
        }
    })

/** Whether [step] is a loss or a delete of [list]. */
private fun ends(
    step: Pair<Step, String>,
    list: String,
): Boolean = step.second == list && (step.first == Step.Gone || step.first == Step.Lost)

/** Whether, before step [at] of [run], the last denial of that list's create came after its last give-back. */
private fun denied(
    run: List<Pair<Step, String>>,
    at: Int,
): Boolean {
    val ofList = run.take(at).filter { it.second == run[at].second }.map { it.first }
    return ofList.lastOrNull { it == Step.CreateDenied || it == Step.Back } == Step.CreateDenied
}

/** How the denied create of [list] stands after the steps of [run]; null: none, or given back. */
private fun created(
    run: List<Pair<Step, String>>,
    list: String,
): ListDenial? =
    run.filter { it.second == list }.fold(null) { now: ListDenial?, (step, _) ->
        when {
            now == null -> Held.takeIf { step == Step.CreateDenied }
            now != Held -> now
            step == Step.Back -> null
            step == Step.Gone -> Dropped
            step == Step.Lost -> Lost
            else -> now
        }
    }
