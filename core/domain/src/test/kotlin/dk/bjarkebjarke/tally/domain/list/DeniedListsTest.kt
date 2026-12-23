package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ItemChange.Create
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import dk.bjarkebjarke.tally.domain.list.ListDenial.Classify
import dk.bjarkebjarke.tally.domain.list.ListDenial.Dropped
import dk.bjarkebjarke.tally.domain.list.ListDenial.Held
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-128.4 SYNC-02.5 SYNC-02.6

private const val RUNS = 2000

/** The property's steps, [weight]ed to changes made and denied, so that the runs reach a hold of several of them. */
private enum class Step(
    val weight: Int,
) {
    Made(4),
    Denied(5),
    CreateDenied(3),
    Back(2),
    Gone(1),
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

        // The create's own message says it all: no "list is gone" for each change made before the loss.
        test("a lost create drops what was held and the changes made before the loss, not one made after it") {
            val lists = DeniedLists<String>()
            lists.changed(1)
            lists.createDenied("l")
            lists.changeDenied("l", 1, "add") shouldBe Held
            lists.changed(3)
            lists.changed(2) // noted out of order
            lists.gone("l")
            lists.changed(4)
            lists.changeDenied("l", 3, "tick") shouldBe Dropped
            lists.changeDenied("l", 4, "after the loss") shouldBe Classify
            lists.changeDenied("m", 3, "other list") shouldBe Classify
            lists.createDenied("l") // lost for good
            lists.changeDenied("l", 2, "late") shouldBe Dropped
            lists.back("l") shouldBe emptyList()
            lists.changeDenied("l", 2, "late") shouldBe Dropped
        }

        test("a create never denied holds nothing and cannot be lost") {
            val lists = DeniedLists<String>()
            lists.changed(1)
            lists.gone("l")
            lists.changeDenied("l", 1, "add") shouldBe Classify
            lists.back("l") shouldBe emptyList()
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

        // Property: against the rule read off the steps so far, with no state kept: a list's create counts as denied
        // from its denial to its give-back, lost for good from a loss while denied; what was held since that denial
        // comes back, each change once, in the order made. Another list's steps never matter.
        test("holds, gives back and drops as the steps of that list alone say") {
            var several = 0
            checkAll(RUNS, Arb.list(Arb.pair(steps, Arb.element("l", "m")), 1..40)) { run ->
                val lists = DeniedLists<Long>()
                val open = mapOf("l" to ArrayDeque<Long>(), "m" to ArrayDeque()) // made, not answered; the last first
                val held = mapOf("l" to sortedSetOf<Long>(), "m" to sortedSetOf())
                var number = 0L
                run.forEachIndexed { at, (step, list) ->
                    val lost = run.take(at).indices.firstOrNull { run[it] == Step.Gone to list && denied(run, it) }
                    val denied = lost == null && denied(run, at)
                    withClue("step $at of $run") {
                        when (step) {
                            Step.Made -> {
                                lists.changed(++number)
                                open.getValue(list).addFirst(number)
                            }

                            Step.Denied -> {
                                val change = open.getValue(list).removeFirstOrNull() ?: return@withClue
                                val madeBefore =
                                    lost != null && change <= run.take(lost).count { it.first == Step.Made }
                                lists.changeDenied(list, change, change) shouldBe
                                    when {
                                        denied -> Held.also { held.getValue(list) += change }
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
                                lists.gone(list)
                                held.getValue(list).clear()
                            }
                        }
                    }
                }
            }
            withClue("times several changes were given back") { (several > RUNS / 20) shouldBe true }
        }
    })

/** Whether, before step [at] of [run], the last denial of that list's create came after its last give-back. */
private fun denied(
    run: List<Pair<Step, String>>,
    at: Int,
): Boolean {
    val ofList = run.take(at).filter { it.second == run[at].second }.map { it.first }
    return ofList.lastOrNull { it == Step.CreateDenied || it == Step.Back } == Step.CreateDenied
}
