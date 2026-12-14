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
        latest = number
    }

    fun gone(number: Long) =
        creates[number]?.apply {
            state = "gone"
            lostAt = latest
            held.clear()
        }

    private fun of(number: Long) = creates.headMap(number).values.lastOrNull()

    fun queued(
        number: Long,
        change: ItemChange,
    ) {
        creates
            .headMap(number)
            .values
            .filter { it.state != "gone" }
            .forEach { it.queued[number] = change }
        latest = number
    }

    fun denied(
        number: Long,
        change: ItemChange,
    ): UpdateDenial {
        val create = of(number)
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
        test("a tick or edit of an item this client did not create, or whose create was not denied, is classified") {
            val creates = DeniedCreates<String>()
            creates.updateDenied("l", 1, SetHave("x", true), "tick") shouldBe Classify
            creates.sent("l", "x", 2)
            creates.updateDenied("l", 3, Edit("x"), "edit") shouldBe Classify
            creates.back("l", "x", 2) shouldBe emptyList()
            creates.denied("l", "x", 2) // answered: forgotten, so a late denial or loss of it changes nothing
            creates.gone("l", "x", 2)
            creates.updateDenied("l", 4, SetHave("x", true), "tick") shouldBe Classify
        }

        // R3-01, R4-01 of #667: an Undo refused (L5) with a Save of a name and "I have it" after it: both are held, and
        // come back in the order they were made once the Undo's resend or another phone's restore made the item exist.
        test("a tick and an edit denied after their item's own create was denied are held and given back in order") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, Edit("x", setOf(Name)), "edit") shouldBe Held
            creates.updateDenied("l", 3, SetHave("y", true), "other item") shouldBe Classify
            creates.updateDenied("m", 4, SetHave("x", true), "other list") shouldBe Classify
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
        // first; the replay after it must not undo it. A held edit keeps the fields the later one leaves alone.
        test("what a tick or edit queued while the create is denied sets again is not given back") {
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
        }

        // S1-02 of #667: an add denied as the list is full, ticked since: "the list is full", never "this item was
        // removed"; a change made before the loss is quiet too. S1-02 of #926: one made after it (another phone's
        // restore, then a third phone's delete) is classified: "this item was removed".
        test("a lost create drops what it held, and later denials of changes made before the loss are quiet") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            listOf(SetHave("x", true), Edit("x")).forEachIndexed {
                i,
                change,
                ->
                creates.updateSent("l", i + 2L, change)
            }
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, SetHave("x", true), "tick") shouldBe Held
            creates.gone("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 3, Edit("x"), "edit") shouldBe Quiet
            creates.back("l", "x", 1) shouldBe emptyList()
            creates.updateSent("l", 9, SetHave("x", true))
            creates.updateDenied("l", 9, SetHave("x", true), "tick after the loss") shouldBe Classify
        }

        // R1-01, S1-01 of #926: a tick or edit that landed while the create was in flight (on another phone's
        // restore), or after a delete and an Undo made while its resend was, is newer than the held one: not undone.
        test("a change queued after the create, before its denial or after a later create, is not undone") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.updateSent("l", 2, Edit("x", setOf(Name)))
            creates.updateSent("l", 3, Edit("x", setOf(Name)))
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, Edit("x", setOf(Name)), "A") shouldBe Held
            creates.back("l", "x", 1) shouldBe emptyList()
            creates.sent("l", "x", 4)
            creates.updateSent("l", 5, SetHave("x", true))
            creates.denied("l", "x", 4)
            creates.updateDenied("l", 5, SetHave("x", true), "tick") shouldBe Held
            creates.sent("l", "x", 7) // after a delete (6), with the resend of 4 in flight
            creates.updateSent("l", 8, SetHave("x", false))
            creates.back("l", "x", 4) shouldBe emptyList()
        }

        // Undo, delete, Undo again: a change made after the second Undo is the second's, whatever the first's state;
        // once the second is answered, the first is forgotten with it (all made before it were answered).
        test("a denied change belongs to the last create of its item noted before it") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.denied("l", "x", 1)
            creates.sent("l", "x", 3)
            creates.updateDenied("l", 2, SetHave("x", true), "tick of the first") shouldBe Held
            creates.updateDenied("l", 4, SetHave("x", true), "tick of the second") shouldBe Classify
            creates.gone("l", "x", 1)
            creates.updateDenied("l", 5, Edit("x"), "edit of the second") shouldBe Classify
            creates.denied("l", "x", 3)
            creates.updateDenied("l", 6, Edit("x"), "edit of the second") shouldBe Held
            creates.back("l", "x", 3) shouldBe listOf("edit of the second" to Edit("x"))
            creates.updateDenied("l", 2, SetHave("x", true), "tick of the first") shouldBe Classify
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
