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
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.set
import io.kotest.property.checkAll

// trace: M2-20.4
// trace: M2-20.4.2
// trace: M2-128.4.2.2
// trace: M2-321.1

private const val RUNS = 2000

/**
 * The property's steps by their op: a create sent (0), a tick or edit queued (1), denied (2) or landed (6), a create
 * denied (3), answered (4), lost (5) or found (7); weighted to queued, denied and held changes, so the runs reach a
 * give-back of several changes and one cut by a later change often enough.
 */
private val OPS = listOf(0, 1, 1, 1, 1, 2, 2, 2, 3, 3, 4, 4, 5, 6, 7)

private val anyUpdate: Arb<ItemChange> =
    Arb.choice(Arb.boolean().map { SetHave("x", it) }, Arb.set(Arb.enum<ItemField>(), 1..2).map { Edit("x", it) })

/**
 * A create of the oracle: whether it was denied, found (when: [foundAt]) or lost (and when), what it holds, what was
 * queued after it, and the server's item when found.
 */
private class OracleCreate {
    var state = "sent"
    var lostAt = 0L
    var foundAt = 0L
    var have: Boolean? = null
    val held = sortedMapOf<Long, ItemChange>()
    val queued = sortedMapOf<Long, ItemChange>()
}

/**
 * M2-20.4's rule written apart from the code: a tick or edit belongs to the last known create before it; held while it
 * is denied, quiet once lost if made before the loss. An answered create gives back what it held, in order, less what
 * a later change queued after it sets again, and forgets itself and the creates before it. M2-20.4.2: a denied create
 * found there waits, still holding the denials of the changes it owns queued before its find, till each of those is
 * answered (kept apart from the code's bookkeeping: each change's owner and the changes not answered yet).
 */
private class Oracle {
    val creates = sortedMapOf<Long, OracleCreate>()
    var cuts = 0 // held changes given back narrower, or not at all, for a later queued one
    private var latest = 0L
    private val owner = HashMap<Long, Long>() // each queued change's create: the item's last before it
    private val unanswered = sortedSetOf<Long>()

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
        creates
            .headMap(number)
            .keys
            .lastOrNull()
            ?.let { owner[number] = it }
        unanswered += number
        latest = maxOf(latest, number)
    }

    /** Whether the create numbered [create] owns a change queued up to [upTo] not answered yet. */
    private fun waits(
        create: Long,
        upTo: Long,
    ) = unanswered.any { owner[it] == create && it <= upTo }

    private fun waiting(at: Long) = creates[at]?.let { it.state == "found" && waits(at, it.foundAt) } == true

    fun found(
        number: Long,
        have: Boolean?,
    ): List<Pair<Long, ItemChange>> {
        val create = creates[number]?.takeIf { it.state != "gone" }
        val upTo = if (create?.state == "found") create.foundAt else latest // found again: what it waited for stays
        if (create == null || !waits(number, upTo)) return back(number)
        create.state = "found"
        create.foundAt = upTo
        create.have = have
        return emptyList()
    }

    /** Every found create no longer waiting gives back, the oldest first, each on its own have (S1-01 of #973). */
    fun answered(number: Long): List<GivenBack<Long>> {
        unanswered -= number
        val ready = creates.filter { (at, create) -> create.state == "found" && !waiting(at) }.keys.toList()
        return ready.mapNotNull { at -> creates[at]?.let { create -> GivenBack(create.have, back(at)) } }
    }

    fun denied(
        number: Long,
        change: ItemChange,
    ): UpdateDenial {
        val (at, create) = creates.headMap(number).entries.lastOrNull() ?: return Classify
        val owned = owner[number] == at && number <= create.foundAt && number in unanswered
        return when (create.state) {
            "denied" -> Held.also { create.held[number] = change }
            "found" -> if (owned) Held.also { create.held[number] = change } else Classify
            "gone" -> if (number <= create.lostAt) Quiet else Classify
            else -> Classify
        }
    }

    fun back(number: Long): List<Pair<Long, ItemChange>> {
        val create = creates[number]?.takeIf { it.state != "gone" } ?: return emptyList()
        // Forgets it and the creates before it, but not a found one still waiting for answers: it holds what is
        // denied of them yet.
        creates.keys.filter { it == number || (it < number && !waiting(it)) }.forEach(creates::remove)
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

        // M2-20.4.2 (S1-01 of #957, R4-01 of #667): Ann's Undo is denied, and so is her tick queued after it, but each
        // rejection restarts the write stream, so the tick's denial can come after the Undo's read-back found another
        // phone's restore there. The found create keeps the item's have and holds what is denied of the changes queued
        // before it, till each is answered; a later rename (queued after the read-back) is not waited for, and wins.
        // Negative: a lost or unknown create keeps nothing; an answer of another item, or one landed, holds nothing; a
        // denial of a change queued after it is classified. (One with nothing unanswered gives back at once: below.)
        test("a denied create found there gives back what it held once every change queued before is answered") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.updateSent("l", 2, Edit("x", setOf(ReleaseYear)))
            creates.updateSent("l", 3, SetHave("x", true))
            creates.updateSent("l", 4, Edit("x", setOf(Name, ReleaseYear)))
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, Edit("x", setOf(ReleaseYear)), "year") shouldBe Held
            creates.answered("l", "x", 2) shouldBe emptyList()
            creates.found("l", "x", 1, false) shouldBe emptyList() // the tick and the edit are not answered yet
            creates.updateSent("l", 5, Edit("x", setOf(Name))) // queued after the read-back: not waited for
            creates.answered("l", "x", 5) shouldBe emptyList()
            creates.updateDenied("l", 3, SetHave("x", true), "tick") shouldBe Held
            creates.answered("l", "x", 3) shouldBe emptyList()
            creates.answered("l", "y", 4) shouldBe emptyList() // another item
            creates.answered("m", "x", 4) shouldBe emptyList() // another list
            creates.updateDenied("l", 4, Edit("x", setOf(Name, ReleaseYear)), "rename, year") shouldBe Held
            val back = listOf("tick" to SetHave("x", true), "rename, year" to Edit("x", setOf(ReleaseYear)))
            creates.answered("l", "x", 4) shouldBe listOf(GivenBack(false, back))
            creates.updateDenied("l", 5, Edit("x", setOf(Name)), "rename") shouldBe Classify // given back: forgotten
            creates.answered("l", "x", 5) shouldBe emptyList()
            // One answered (landed) closes too; what was held comes back once the last is answered, landed or denied.
            creates.sent("l", "x", 11)
            creates.updateSent("l", 12, SetHave("x", true))
            creates.updateSent("l", 13, Edit("x", setOf(Name)))
            creates.denied("l", "x", 11)
            creates.updateDenied("l", 12, SetHave("x", true), "tick") shouldBe Held
            creates.found("l", "x", 11, null) shouldBe emptyList()
            creates.updateSent("l", 14, Edit("x", setOf(ReleaseYear)))
            creates.updateDenied("l", 14, Edit("x", setOf(ReleaseYear)), "year after") shouldBe Classify
            creates.answered("l", "x", 14) shouldBe emptyList()
            creates.answered("l", "x", 12) shouldBe emptyList()
            creates.answered("l", "x", 13) shouldBe listOf(GivenBack(null, listOf("tick" to SetHave("x", true))))
            // A lost create, or one not known, is not kept.
            creates.sent("l", "x", 31)
            creates.updateSent("l", 32, SetHave("x", true))
            creates.denied("l", "x", 31)
            creates.gone("l", "x", 31)
            creates.found("l", "x", 31, false) shouldBe emptyList()
            creates.found("l", "z", 31, false) shouldBe emptyList()
            creates.updateDenied("l", 32, SetHave("x", true), "tick") shouldBe Quiet
            creates.answered("l", "x", 32) shouldBe emptyList()
        }

        // trace: M2-128.4.2.2.6
        test("a last tick or untick never sent is planned whatever its item was found with, a denied one is not") {
            val untick = "untick" to SetHave("x", false)
            val both = listOf("tick" to SetHave("x", true), "name" to Edit("x", setOf(ItemField.Name)), untick)
            val planned = { have: Boolean, changes: List<Pair<String, ItemChange>>, unsent: String ->
                CountedWrites.replayed(listOf(GivenBack(have, changes).sure { it == unsent })).map { (made, batch) ->
                    made to batch.haveCountDelta
                }
            }
            planned(false, listOf(untick), "untick") shouldBe listOf("untick" to -1)
            planned(true, listOf(untick), "untick") shouldBe listOf("untick" to -1)
            planned(false, listOf(untick), "") shouldBe emptyList()
            planned(false, both, "untick") shouldBe listOf("name" to 0, "untick" to -1)
            planned(false, both, "tick") shouldBe listOf("tick" to 1, "name" to 0, "untick" to -1)
            planned(false, both.dropLast(1), "tick") shouldBe listOf("tick" to 1, "name" to 0)
            planned(true, both.dropLast(1), "tick") shouldBe listOf("tick" to 1, "name" to 0)
            planned(true, listOf(both[1]), "name") shouldBe listOf("name" to 0)
        }

        // S1-01 of #973: Ann's Undo (1), her rename (2), her delete (3, not noted) and her Undo again (4), then her
        // tick (5), all offline. The rename is denied and held on the first Undo; Bob's restore lands, so both Undos
        // are found there. A change waits only on its own create, the item's last before it (S2-01 of #973): the
        // first Undo gives its rename back at its find, the second its tick once the tick is answered, on its have.
        // Negatives: a change queued after a later create was found is that create's, classified, never held by an
        // older one; an older found create still waiting when a later one gives back is kept, and gives back after.
        test("a found create waits only for the changes it owns, and each gives back on its own have") {
            val creates = DeniedCreates<String>()
            creates.sent("l", "x", 1)
            creates.updateSent("l", 2, Edit("x", setOf(Name)))
            creates.sent("l", "x", 4)
            creates.updateSent("l", 5, SetHave("x", true))
            creates.denied("l", "x", 1)
            creates.updateDenied("l", 2, Edit("x", setOf(Name)), "rename") shouldBe Held
            creates.answered("l", "x", 2) shouldBe emptyList()
            creates.denied("l", "x", 4)
            creates.found("l", "x", 1, false) shouldBe listOf("rename" to Edit("x", setOf(Name))) // not the tick
            creates.found("l", "x", 4, false) shouldBe emptyList() // its tick is not answered yet
            creates.updateDenied("l", 5, SetHave("x", true), "tick") shouldBe Held
            creates.answered("l", "x", 5) shouldBe listOf(GivenBack(false, listOf("tick" to SetHave("x", true))))
            creates.updateDenied("l", 6, SetHave("x", false), "untick") shouldBe Classify // both given back: forgotten
            // S2-01: Undo 14 is found before its untick (16) is queued, then Undo 11: 16 is 14's, after its find.
            creates.sent("l", "x", 11)
            creates.sent("l", "x", 14)
            creates.updateSent("l", 15, SetHave("x", true))
            creates.denied("l", "x", 11)
            creates.denied("l", "x", 14)
            creates.found("l", "x", 14, true) shouldBe emptyList()
            creates.updateSent("l", 16, SetHave("x", false))
            creates.found("l", "x", 11, false) shouldBe emptyList() // it owns nothing: given back at once, empty
            creates.updateDenied("l", 15, SetHave("x", true), "tick") shouldBe Held
            creates.answered("l", "x", 15) shouldBe listOf(GivenBack(true, emptyList<Pair<String, ItemChange>>()))
            creates.updateDenied("l", 16, SetHave("x", false), "untick") shouldBe Classify // read back, not held
            creates.answered("l", "x", 16) shouldBe emptyList()
            // Answered out of order (the code allows it): Undo 21 waits for its rename when Undo 24 gives back.
            creates.sent("l", "x", 21)
            creates.updateSent("l", 22, Edit("x", setOf(Name)))
            creates.sent("l", "x", 24)
            creates.denied("l", "x", 21)
            creates.found("l", "x", 21, false) shouldBe emptyList()
            creates.denied("l", "x", 24)
            creates.found("l", "x", 24, true) shouldBe emptyList() // owns nothing: given back at once; 21 is kept
            creates.updateDenied("l", 22, Edit("x", setOf(Name)), "rename") shouldBe Held
            creates.answered("l", "x", 22) shouldBe listOf(GivenBack(false, listOf("rename" to Edit("x", setOf(Name)))))
        }

        // M2-321.1: a tap on Undo waits while its step is held, so it must hear of one that is never given back.
        test("what is held and not given back is told of as dropped: set again later, lost, or of a forgotten create") {
            val dropped = mutableListOf<String>()
            val creates = DeniedCreates<String>(dropped::add)
            val hold = { number: Long, change: ItemChange, name: String ->
                creates.updateSent("l", number, change)
                creates.updateDenied("l", number, change, name) shouldBe Held
            }
            creates.sent("l", "x", 1)
            creates.denied("l", "x", 1)
            hold(2, SetHave("x", true), "tick")
            hold(3, Edit("x", setOf(Name, ReleaseYear)), "rename, year")
            hold(4, SetHave("x", false), "untick")
            creates.updateSent("l", 5, Edit("x", setOf(Name)))
            dropped shouldBe emptyList() // held yet
            creates.back("l", "x", 1).map { it.first } shouldBe listOf("rename, year", "untick")
            dropped shouldBe listOf("tick")
            creates.sent("l", "x", 11)
            creates.denied("l", "x", 11)
            hold(12, SetHave("x", true), "of the older add")
            creates.sent("l", "x", 13)
            creates.denied("l", "x", 13)
            hold(14, SetHave("x", true), "of the newer add")
            creates.back("l", "x", 13).map { it.first } shouldBe listOf("of the newer add")
            dropped shouldBe listOf("tick", "of the older add")
            creates.sent("l", "x", 21)
            creates.denied("l", "x", 21)
            hold(22, SetHave("x", true), "lost")
            repeat(2) { creates.gone("l", "x", 21) }
            dropped shouldBe listOf("tick", "of the older add", "lost")
        }

        // R1-03 of #1502: a Save of an item missing from the phone's copy as its create was refused is not told of as
        // "this item was removed". Negative: an item not created here, of another list, landed or lost; and one created
        // again since (an Undo), which the copy shows.
        test("an item waits while its last create is denied and not answered") {
            val creates = DeniedCreates<String>()
            creates.waiting("l", "x") shouldBe false
            creates.sent("l", "x", 1)
            creates.waiting("l", "x") shouldBe false
            creates.denied("l", "x", 1)
            creates.waiting("l", "x") shouldBe true
            creates.waiting("m", "x") shouldBe false
            creates.waiting("l", "y") shouldBe false
            creates.sent("l", "x", 2)
            creates.waiting("l", "x") shouldBe false
            creates.denied("l", "x", 2)
            creates.updateSent("l", 3, SetHave("x", true))
            creates.found("l", "x", 2, false) shouldBe emptyList()
            creates.waiting("l", "x") shouldBe true // for the answer of the tick
            creates.answered("l", "x", 3) shouldBe listOf(GivenBack(false, emptyList<Pair<String, ItemChange>>()))
            creates.waiting("l", "x") shouldBe false
            creates.sent("l", "x", 4)
            creates.denied("l", "x", 4)
            creates.gone("l", "x", 4)
            creates.waiting("l", "x") shouldBe false
        }

        // Property: over random creates, denials, answers, finds and losses of one item's creates, each in any state,
        // with ticks and edits queued between them and denied or landed in a random order, each answered once, each
        // denial is answered as the oracle says, and an answered or found create gives back what the oracle does,
        // then or once the last change queued before its find is answered (M2-20.4.2). After each step the item waits
        // as the oracle's last create does (R1-03 of #1502), and each change held till then is held yet, or was given
        // back or told of as dropped, once (M2-321.1).
        test("each denied tick or edit is held, quiet or classified as its create's state says") {
            val step =
                Arb.bind(
                    Arb.element(OPS),
                    Arb.int(0..7),
                    anyUpdate,
                ) { op, pick, change -> Triple(op, pick, change) }
            val seen = mutableSetOf<Any>()
            checkAll(RUNS, Arb.list(step, 10..60)) { steps ->
                val dropped = mutableListOf<Long>()
                val creates = DeniedCreates<Long>(dropped::add)
                val back = mutableListOf<Long>()
                val held = mutableSetOf<Long>()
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
                            val expected = oracle.denied(n, c).also(seen::add)
                            withClue("$n after $steps") { creates.updateDenied("l", n, c, n) shouldBe expected }
                            if (expected == Held) held += n
                            back += answered(creates, oracle, n, seen, steps)
                        }

                        op == 6 && noted.isNotEmpty() -> {
                            back += answered(creates, oracle, noted.removeAt(pick % noted.size).first, seen, steps)
                        }

                        op == 7 && create != null -> {
                            val have = listOf(null, false, true)[pick % 3]
                            val expected = oracle.found(create, have)
                            withClue("found $create after $steps") {
                                creates.found("l", "x", create, have) shouldBe expected
                            }
                            back += expected.map { it.first }
                            if (oracle.creates[create]?.state == "found") seen += "waits"
                            if (expected.size > 1) seen += "given back"
                        }

                        op == 3 && create != null -> {
                            creates.denied("l", "x", create)
                            oracle.creates[create]?.takeIf { it.state == "sent" }?.state = "denied"
                        }

                        op == 4 && create != null -> {
                            val cuts = oracle.cuts
                            val expected = oracle.back(create)
                            withClue("back $create after $steps") { creates.back("l", "x", create) shouldBe expected }
                            back += expected.map { it.first }
                            if (expected.size > 1) seen += "given back"
                            if (oracle.cuts > cuts) seen += "cut"
                        }

                        create != null -> {
                            creates.gone("l", "x", create)
                            oracle.gone(create)
                        }
                    }
                    withClue("waiting after $steps") {
                        val last = oracle.creates.values.lastOrNull()
                        creates.waiting("l", "x") shouldBe (last?.state in setOf("denied", "found"))
                    }
                    withClue("held, given back $back or dropped after $steps") {
                        (back + dropped + oracle.creates.values.flatMap { it.held.keys }).sorted() shouldBe
                            held.sorted()
                    }
                }
            }
            // The runs reach each answer, a create giving back more than one change and one giving back less for a
            // later queued change, a found create waiting and giving back once answered, or the property checks less.
            seen shouldBe UpdateDenial.entries.toSet() + "given back" + "cut" + "waits" + "given back late"
        }
    })

/** The answer of the change numbered [number]: what the code gives back is what the [oracle] does; the numbers. */
private fun answered(
    creates: DeniedCreates<Long>,
    oracle: Oracle,
    number: Long,
    seen: MutableSet<Any>,
    steps: Any,
): List<Long> {
    val expected = oracle.answered(number)
    withClue("answered $number after $steps") { creates.answered("l", "x", number) shouldBe expected }
    if (expected.any { it.changes.isNotEmpty() }) seen += "given back late"
    if (expected.any { it.changes.size > 1 }) seen += "given back"
    return expected.flatMap { it.changes }.map { it.first }
}
