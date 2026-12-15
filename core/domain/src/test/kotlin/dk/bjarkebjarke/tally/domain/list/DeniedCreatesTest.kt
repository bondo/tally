package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ItemChange.Edit
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import dk.bjarkebjarke.tally.domain.list.ItemField.Name
import dk.bjarkebjarke.tally.domain.list.ItemField.ReleaseYear
import dk.bjarkebjarke.tally.domain.list.UpdateDenial.Classify
import dk.bjarkebjarke.tally.domain.list.UpdateDenial.Held
import dk.bjarkebjarke.tally.domain.list.UpdateDenial.Quiet
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.set
import io.kotest.property.checkAll

// trace: M2-20.4

private const val RUNS = 2000

private val anyUpdate: Arb<ItemChange> =
    Arb.choice(Arb.boolean().map { SetHave("x", it) }, Arb.set(Arb.enum<ItemField>(), 1..2).map { Edit("x", it) })

/** A create of the oracle: whether it was denied or lost (and when), what it holds and what was queued after it. */
private class OracleCreate {
    var state = "sent"
    var lostAt = 0L
    val held = sortedMapOf<Long, ItemChange>()
    val queued = sortedMapOf<Long, ItemChange>()
}

/**
 * M2-20.4's rule written apart from the code: a tick or edit belongs to the last known create before it; held while it
 * is denied, quiet once lost if made before the loss. An answered create gives back what it held, in order, less what
 * a later change queued after it sets again, and forgets itself and the creates before it.
 */
private class Oracle {
    val creates = sortedMapOf<Long, OracleCreate>()
    var cuts = 0 // held changes given back narrower, or not at all, for a later queued one
    private var latest = 0L

    fun sent(number: Long) {
        creates[number] = OracleCreate()
        latest = maxOf(latest, number)
    }

    fun gone(number: Long) =
        creates[number]?.apply {
            state = "gone"
            lostAt = latest
            held.clear()
        }

    fun queued(
        number: Long,
        change: ItemChange,
    ) {
        for (create in creates.headMap(number).values) if (create.state != "gone") create.queued[number] = change
        latest = maxOf(latest, number)
    }

    fun denied(
        number: Long,
        change: ItemChange,
    ): UpdateDenial {
        val create = creates.headMap(number).values.lastOrNull()
        return when (create?.state) {
            "denied" -> Held.also { create.held[number] = change }
            "gone" -> if (number <= create.lostAt) Quiet else Classify
            else -> Classify
        }
    }

    fun back(number: Long): List<Pair<Long, ItemChange>> {
        val create = creates[number]?.takeIf { it.state != "gone" } ?: return emptyList()
        creates.headMap(number + 1).clear()
        return create.held.mapNotNull { (made, change) ->
            val later = create.queued.filterKeys { it > made }.values
            val rest =
                when (change) {
                    is SetHave -> change.takeIf { _ -> later.none { it is SetHave } }
                    is Edit -> Edit("x", change.fields - later.filterIsInstance<Edit>().flatMap { it.fields }.toSet())
                    else -> change
                }
            if (rest != change) cuts++
            rest?.takeUnless { it is Edit && it.fields.isEmpty() }?.let { made to it }
        }
    }
}

class DeniedCreatesTest :
    FunSpec({
        // R3-01, R4-01 of #667: an Undo refused (L5) with a Save of a name and "I have it" after it: both are held, and
        // come back in the order they were made once the Undo's resend or another phone's restore made the item exist.
        // Negative: a tick or edit of an item not created here, or whose create was not denied, is classified.
        test("a tick and an edit denied after their item's own create was denied are held and given back in order") {
            val creates = DeniedCreates<String>()
            creates.updateDenied("m", 1, SetHave("x", true), "tick") shouldBe Classify
            creates.sent("m", "x", 2)
            creates.updateDenied("m", 3, Edit("x"), "edit") shouldBe Classify
            creates.back("m", "x", 2) shouldBe emptyList()
            creates.denied("m", "x", 2) // answered: forgotten, so a late denial or loss of it changes nothing
            creates.gone("m", "x", 2)
            creates.updateDenied("m", 4, SetHave("x", true), "tick") shouldBe Classify
            creates.sent("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, Edit("x", setOf(Name)), "edit") shouldBe Held
            creates.updateDenied("l", 3, SetHave("y", true), "other item") shouldBe Classify
            creates.updateDenied("n", 4, SetHave("x", true), "other list") shouldBe Classify
            creates.updateDenied("l", 5, SetHave("x", true), "tick") shouldBe Held
            creates.denied("l", "x", 1) // the resend's denial: still held
            creates.updateDenied("l", 6, SetHave("x", false), "untick") shouldBe Held
            creates.back("l", "x", 1) shouldBe
                listOf("edit" to Edit("x", setOf(Name)), "tick" to SetHave("x", true), "untick" to SetHave("x", false))
            // Answered: a later denial of the item is M2-20.2's again (another phone deleted it: ItemRemoved shown).
            creates.updateDenied("l", 7, SetHave("x", true), "tick") shouldBe Classify
            creates.back("l", "x", 1) shouldBe emptyList()
        }

        // Self-review: with the resend queued the item is back in the phone's copy, and a tick or edit made then lands
        // first; the replay after it must not undo it. A held edit keeps the fields the later one leaves alone. R1-01,
        // S1-01 of #926: the same for one queued before the denial (it landed on another phone's restore) or after a
        // delete and an Undo made while the resend was in flight.
        test("what a tick or edit queued after the create sets again is not given back") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.updateSent("l", 2, Edit("x", setOf(Name, ReleaseYear))) // before the denial, and held
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, Edit("x", setOf(Name, ReleaseYear)), "rename, year") shouldBe Held
            creates.updateDenied("l", 3, SetHave("x", true), "tick") shouldBe Held
            creates.updateSent("l", 4, Edit("x", setOf(Name)))
            creates.updateSent("l", 5, SetHave("x", false))
            creates.updateSent("l", 6, Edit("y", setOf(ReleaseYear))) // another item
            creates.back("l", "x", 1) shouldBe listOf("rename, year" to Edit("x", setOf(ReleaseYear)))
            creates.sent("l", "x", 11)
            creates.updateSent("l", 12, Edit("x", setOf(Name)))
            creates.updateSent("l", 13, Edit("x", setOf(Name)))
            creates.denied("l", "x", 11)
            creates.updateDenied("l", 12, Edit("x", setOf(Name)), "A") shouldBe Held
            creates.back("l", "x", 11) shouldBe emptyList()
            creates.sent("l", "x", 14)
            creates.updateSent("l", 15, SetHave("x", true))
            creates.denied("l", "x", 14)
            creates.updateDenied("l", 15, SetHave("x", true), "tick") shouldBe Held
            creates.sent("l", "x", 17) // after a delete (16), with the resend of 14 in flight
            creates.updateSent("l", 18, SetHave("x", false))
            creates.back("l", "x", 14) shouldBe emptyList()
        }

        // S1-02 of #667: an add denied as the list is full, ticked since: "the list is full", never "this item was
        // removed"; a change made before the loss is quiet too. S1-02 of #926: one made after it (another phone's
        // restore, then a third phone's delete) is classified: "this item was removed".
        test("a lost create drops what it held, and later denials of changes made before the loss are quiet") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.updateSent("l", 3, Edit("x")) // noted out of order (S2-01 of #926): the loss is still after 3
            creates.updateSent("l", 2, SetHave("x", true))
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, SetHave("x", true), "tick") shouldBe Held
            creates.gone("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 3, Edit("x"), "edit") shouldBe Quiet
            creates.back("l", "x", 1) shouldBe emptyList()
            creates.updateSent("l", 9, SetHave("x", true))
            creates.updateDenied("l", 9, SetHave("x", true), "tick after the loss") shouldBe Classify
        }

        // Property: over random creates, denials, answers and losses of one item's creates, each in any state, with
        // ticks and edits queued between them and denied in a random order, each denial is answered as the oracle
        // says, and an answered create gives back what the oracle does.
        test("each denied tick or edit is held, quiet or classified as its create's state says") {
            val step =
                Arb.bind(
                    Arb.int(0..5),
                    Arb.int(0..7),
                    anyUpdate,
                ) { op, pick, change -> Triple(op, pick, change) }
            val seen = mutableSetOf<Any>()
            checkAll(RUNS, Arb.list(step, 10..60)) { steps ->
                val creates = DeniedCreates<Long>()
                val oracle = Oracle()
                val made = mutableListOf<Long>()
                val noted = mutableListOf<Pair<Long, ItemChange>>()
                var number = 0L
                steps.forEach { (op, pick, change) ->
                    val create = made.getOrNull(pick % made.size.coerceAtLeast(1))
                    when {
                        op == 0 -> {
                            creates.sent("l", "x", ++number)
                            oracle.sent(number)
                            made += number
                        }

                        op == 1 -> {
                            noted += ++number to change
                            creates.updateSent("l", number, change)
                            oracle.queued(number, change)
                        }

                        op == 2 && noted.isNotEmpty() -> {
                            val (n, c) = noted.removeAt(pick % noted.size)
                            withClue("$n after $steps") {
                                creates.updateDenied("l", n, c, n) shouldBe oracle.denied(n, c).also(seen::add)
                            }
                        }

                        op == 3 && create != null -> {
                            creates.denied("l", "x", create)
                            oracle.creates[create]?.takeIf { it.state == "sent" }?.state = "denied"
                        }

                        op == 4 && create != null -> {
                            val cuts = oracle.cuts
                            val expected = oracle.back(create)
                            withClue("back $create after $steps") { creates.back("l", "x", create) shouldBe expected }
                            if (expected.size > 1) seen += "given back"
                            if (oracle.cuts > cuts) seen += "cut"
                        }

                        create != null -> {
                            creates.gone("l", "x", create)
                            oracle.gone(create)
                        }
                    }
                }
            }
            // The runs reach each answer, a create giving back more than one change and one giving back less for a
            // later queued change, or the property checks less.
            seen shouldBe UpdateDenial.entries.toSet() + "given back" + "cut"
        }
    })
