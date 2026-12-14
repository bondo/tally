package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.UpdateDenial.Classify
import dk.bjarkebjarke.tally.domain.list.UpdateDenial.Held
import dk.bjarkebjarke.tally.domain.list.UpdateDenial.Quiet
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

// trace: M2-20.4

private const val RUNS = 2000

/** A create of the oracle: its number, whether it was denied, answered back or lost, and what it holds. */
private class OracleCreate(
    val number: Long,
) {
    var state = "sent"
    val held = mutableListOf<Long>()
}

/**
 * The rule of M2-20.4 written out apart from the code: a denied tick or edit belongs to the item's last create noted
 * before it; it is held while that create is denied and not answered, quiet once the create was lost, else classified.
 * An answered create gives back what it held, in the order the changes were made.
 */
private class Oracle {
    val creates = mutableListOf<OracleCreate>()

    fun update(number: Long): UpdateDenial {
        val create = creates.lastOrNull { it.number < number } ?: return Classify
        return when (create.state) {
            "denied" -> Held.also { create.held += number }
            "gone" -> Quiet
            else -> Classify
        }
    }
}

class DeniedCreatesTest :
    FunSpec({
        test("a tick or edit of an item this client did not create, or whose create was not denied, is classified") {
            val creates = DeniedCreates<String>()
            creates.updateDenied("l", "x", 1, "tick") shouldBe Classify
            creates.sent("l", "x", 2)
            creates.updateDenied("l", "x", 3, "edit") shouldBe Classify
            creates.back("l", "x", 2) shouldBe emptyList()
            creates.updateDenied("l", "x", 4, "tick") shouldBe Classify
        }

        // R3-01, R4-01 of #667: an Undo refused (L5) with a Save of a name and "I have it" after it: both are held, and
        // come back in the order they were made once the Undo's resend or another phone's restore made the item exist.
        test("a tick and an edit denied after their item's own create was denied are held and given back in order") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.updateDenied("l", "x", 2, "edit") shouldBe Held
            creates.updateDenied("l", "y", 3, "other item") shouldBe Classify
            creates.updateDenied("m", "x", 4, "other list") shouldBe Classify
            creates.updateDenied("l", "x", 5, "tick") shouldBe Held
            creates.denied("l", "x", 1) // the resend's denial: still held
            creates.updateDenied("l", "x", 6, "untick") shouldBe Held
            creates.back("l", "x", 1) shouldBe listOf("edit", "tick", "untick")
            // Answered: a later denial of the item is M2-20.2's again (another phone deleted it: ItemRemoved shown).
            creates.updateDenied("l", "x", 7, "tick") shouldBe Classify
            creates.back("l", "x", 1) shouldBe emptyList()
        }

        // S1-02 of #667: an add denied as the list is full, ticked since: "the list is full", never "this item was
        // removed"; a later change of an item whose create was lost is quiet too.
        test("a lost create drops what it held, and later denials of its item are quiet") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.updateDenied("l", "x", 2, "tick") shouldBe Held
            creates.gone("l", "x", 1)
            creates.updateDenied("l", "x", 3, "edit") shouldBe Quiet
            creates.back("l", "x", 1) shouldBe emptyList()
        }

        // Undo, delete, Undo again: a change made after the second Undo is the second's, whatever the first's state.
        test("a denied change belongs to the last create of its item noted before it") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.sent("l", "x", 3)
            creates.updateDenied("l", "x", 2, "tick of the first") shouldBe Held
            creates.updateDenied("l", "x", 4, "tick of the second") shouldBe Classify
            creates.gone("l", "x", 1)
            creates.updateDenied("l", "x", 5, "edit of the second") shouldBe Classify
            creates.denied("l", "x", 3)
            creates.updateDenied("l", "x", 6, "edit of the second") shouldBe Held
            creates.back("l", "x", 3) shouldBe listOf("edit of the second")
        }

        // Property: over random creates, denials, answers and losses of one item's creates, with ticks and edits
        // noted between them and denied in a random order, each denial is answered as the oracle says, and an
        // answered create gives back what it held in the order the changes were made.
        test("each denied tick or edit is held, quiet or classified as its create's state says") {
            val step = Arb.bind(Arb.int(0..5), Arb.int(0..7)) { op, pick -> op to pick }
            val seen = mutableSetOf<Any>()
            checkAll(RUNS, Arb.list(step, 10..60)) { steps ->
                val creates = DeniedCreates<Long>()
                val oracle = Oracle()
                val noted = mutableListOf<Long>()
                var number = 0L
                steps.forEach { (op, pick) ->
                    val create = oracle.creates.getOrNull(pick % (oracle.creates.size.coerceAtLeast(1)))
                    when {
                        op == 0 -> {
                            creates.sent("l", "x", ++number)
                            oracle.creates += OracleCreate(number)
                        }

                        op == 1 -> {
                            noted += ++number
                        }

                        op == 2 && noted.isNotEmpty() -> {
                            val change = noted.removeAt(pick % noted.size)
                            withClue("$change after $steps") {
                                creates.updateDenied("l", "x", change, change) shouldBe
                                    oracle.update(change).also(seen::add)
                            }
                        }

                        create == null -> {
                            Unit
                        }

                        op == 3 && create.state in setOf("sent", "denied") -> {
                            creates.denied("l", "x", create.number)
                            create.state = "denied"
                        }

                        op == 4 && create.state != "gone" -> {
                            withClue("back ${create.number} after $steps") {
                                creates.back("l", "x", create.number) shouldBe create.held.sorted()
                            }
                            if (create.held.size > 1) seen += "given back"
                            create.held.clear()
                            create.state = "back"
                        }

                        op == 5 && create.state != "back" -> {
                            creates.gone("l", "x", create.number)
                            create.held.clear()
                            create.state = "gone"
                        }
                    }
                }
            }
            // The runs reach each answer and a create giving back more than one change, or the property checks less.
            seen shouldBe UpdateDenial.entries.toSet() + "given back"
        }
    })
