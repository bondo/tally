package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-128.4.2.2.4 SYNC-01.2 SYNC-02.6
// trace: M2-128.4.2.2 SYNC-01.2 SYNC-02.6

/** The list and its first item are refused: every other run starts so, as a random one seldom gets there. */
private val refused = listOf(Event.Add, Event.Deny, Event.Answer).map { it to 0 }

/** The list landed unseen and counts as refused; an item added then lands, another member removes it, it is read. */
private val gone =
    listOf(Event.Land, Event.Cut, Event.Deny, Event.Add, Event.Answer).map { it to 0 } +
        listOf(Event.They to 2, Event.Items to 0, Event.List to 0, Event.Check to 0)

/** Repeated, all that is on its way is answered, and the list and its items are read. */
private val rest = listOf(Event.Answer, Event.Check, Event.List, Event.Items).map { it to 0 }

class KeptListsPropertyTest :
    FunSpec({
        // Property: over random refusals, resends, finds, losses and changes, also by another member, the items shown
        // are those the user made, as last changed here, less the removed and the lost, each once; and once all is
        // sent, the server has them and the screen shows the server's.
        test("the items shown of a refused list are those the user made, and in the end the server's") {
            val seen = mutableSetOf<String>()
            checkAll(2000, Arb.list(Arb.pair(Arb.element(Event.entries), Arb.int(0..5)), 10..60)) { run ->
                val phone = RefusedPhone()
                val events =
                    when {
                        run.size % 2 == 0 -> refused + run

                        run.size % 6 == 5 -> gone + run.take(run.size % 7)

                        // short, as a later change hides a fault here
                        else -> run
                    }
                val rounds = generateSequence { rest }.takeWhile { !phone.idle }.take(200).flatten()
                for ((event, pick) in events.asSequence() + rounds + rest) {
                    phone.on(event, pick)
                    if (phone.over) break
                    withClue("after $event of $events") { phone.check() }
                }
                if (!phone.over) withClue("the end of $events") { phone.checkEnd() }
                seen += phone.seen + if (phone.over) "list lost" else "let in"
            }
            val changes = setOf("restored", "held here", "given back", "theirs")
            seen shouldBe changes + setOf("unseen", "item found", "item lost", "list lost", "let in")
        }
    })
