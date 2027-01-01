package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-128.4.2.2.4 SYNC-01.2 SYNC-02.6
// trace: M2-128.4.2.2 SYNC-01.2 SYNC-02.6
// trace: M2-389 SYNC-01.2

/** The list and its first item are refused: every other run starts so, as a random one seldom gets there. */
private val refused = listOf(Event.Add, Event.Deny, Event.Answer).map { it to 0 }

/** The list landed unseen and counts as refused; an item added then lands, another member removes it, it is read. */
private val gone =
    listOf(Event.Land, Event.Cut, Event.Deny, Event.Add, Event.Answer).map { it to 0 } +
        listOf(Event.They to 2, Event.Items to 0, Event.List to 0, Event.Check to 0)

/** Repeated, all that is on its way is answered, and the list and its items are read. */
private val rest = listOf(Event.Answer, Event.Check, Event.List, Event.Items).map { it to 0 }

/**
 * M2-389: an item with [changes] held behind its add, one a tick, is removed and brought back; its add lands, and they
 * are queued again behind a second removal, refused as it counts the tick: the copy has the item with the changes.
 */
private fun changedAndRemoved(changes: List<Event>) =
    (listOf(Event.Deny, Event.Add, Event.Answer) + changes)
        .plus(listOf(Event.Remove, Event.Undo, Event.Answer, Event.Check, Event.Answer, Event.Remove))
        .plus(listOf(Event.Answer, Event.Deny))
        .map { it to 0 } + listOf(Event.Check to 1, Event.Offline to 0, Event.Answer to 0)

/**
 * M2-389: the list and an item landed unseen and count as refused; the item is ticked, removed and brought back, its
 * held tick is queued again, and then it is unticked: held behind that Undo.
 */
private val untickedLate =
    listOf(Event.Add to 0, Event.Land to 1) +
        listOf(Event.Cut, Event.Answer, Event.Answer, Event.Tick, Event.Remove, Event.Undo).map { it to 0 } +
        listOf(Event.Answer to 0, Event.Check to 0, Event.Check to 0, Event.Check to 2, Event.Tick to 0)

/** The phone after [events], and then all is sent and read; checked after each. */
private fun followed(events: List<Pair<Event, Int>>): RefusedPhone {
    val phone = RefusedPhone()
    val rounds = generateSequence { rest }.takeWhile { !phone.idle }.take(200).flatten()
    for ((event, pick) in events.asSequence() + rounds + rest) {
        phone.on(event, pick)
        if (phone.over) break
        withClue("after $event of $events") { phone.check() }
    }
    if (!phone.over) withClue("the end of $events") { phone.checkEnd() }
    return phone
}

class KeptListsPropertyTest :
    FunSpec({
        // Property: over random refusals, resends, finds, losses and changes, also by another member, the items shown
        // are those the user made, as last changed here, less the removed and the lost, each once; and once all is
        // sent, the server has them and the screen shows the server's.
        test("the items shown of a refused list are those the user made, and in the end the server's") {
            val seen = mutableSetOf<String>()
            checkAll(2000, Arb.list(Arb.pair(Arb.element(Event.entries), Arb.int(0..5)), 10..60)) { run ->
                val events =
                    when {
                        run.size % 2 == 0 -> refused + run

                        run.size % 6 == 5 -> gone + run.take(run.size % 7)

                        // short, as a later change hides a fault here
                        else -> run
                    }
                val phone = followed(events)
                seen += phone.seen + if (phone.over) "list lost" else "let in"
            }
            val changes = setOf("restored", "held here", "given back", "theirs")
            seen shouldBe changes + setOf("unseen", "item found", "item lost", "list lost", "let in")
        }

        // The changes the copy has are not answered yet: refused, nothing says so, as the removal came after them.
        for (changes in listOf(listOf(Event.Tick), listOf(Event.Tick, Event.Name))) {
            for (answer in listOf(Event.Deny, Event.Answer)) {
                test("an Undo keeps what the copy has only by an older $changes, each then answered by $answer") {
                    val undone = listOf(Event.Undo to 0, Event.Check to 1) + changes.map { answer to 0 }
                    val phone = followed(changedAndRemoved(changes) + undone)
                    phone.over shouldBe false
                    phone.seen shouldContain "restored" // else the run no longer gets to that Undo
                }
            }
        }

        // trace: M2-128.4.2.2.7 SYNC-02.2
        // The list and its item landed unseen; another member ticks it before it is removed, which the server refuses
        // for that, and brought back.
        test("an Undo that finds its item leaves a tick that only another member made") {
            val theirs = listOf(Event.Add to 0, Event.Land to 1, Event.Cut to 0, Event.They to 0)
            val phone = followed(theirs + listOf(Event.Remove to 0, Event.Undo to 0))
            phone.over shouldBe false
            phone.seen shouldContain "item found"
            phone.stored shouldBe listOf("i1" to true)
        }

        test("an untick held here is sent when its check read the item before an older tick landed") {
            followed(untickedLate + listOf(Event.Check to 1, Event.Check to 1)).over shouldBe false
        }

        test("a tick that the copy has only by an older one is sent, as the server may refuse that") {
            followed(untickedLate + listOf(Event.Items, Event.Tick, Event.Deny).map { it to 0 }).over shouldBe false
        }
    })
