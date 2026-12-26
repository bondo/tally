package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M2-379 ITEM-03.1

/** The Undo of a removal's snackbar: what it does at the tap, and once it has read the server. */
class UndoStartTest :
    FunSpec({
        test("an Undo sends, checks the server first or writes nothing") {
            val back = listOf(false, true)
            for (undone in back) {
                for (removed in back) {
                    val start = { there: Boolean -> CountedWrites.undo(there, undone, removed) }
                    withClue("undone: $undone, removed: $removed") {
                        start(false) shouldBe if (undone) UndoStart.Nothing else UndoStart.Send
                        start(true) shouldBe if (removed && !undone) UndoStart.Check else UndoStart.Nothing
                    }
                }
            }
        }

        // The Undo as a create denied before it was sent, so sent 0 times.
        test("a checked Undo creates the item only when the server has none, and is told of when it cannot") {
            val undo = checkNotNull(CountedWrites.batch(ItemChange.Create("a", have = true), null))
            val full = CountedWrites.MAX_ITEMS
            val table =
                listOf(
                    ServerView.Readable(0, null) to AfterDenial.Resend, // the removal landed
                    ServerView.Readable(1, true) to AfterDenial.Drop, // it was refused
                    ServerView.Readable(1, false) to AfterDenial.Drop, // so it was, or another phone's Undo came first
                    ServerView.Readable(full, true) to AfterDenial.Drop,
                    ServerView.Readable(full, null) to AfterDenial.Show,
                    ServerView.Readable(0, null, editable = false) to AfterDenial.Show, // LIST-01.8: nothing is sent
                    ServerView.Readable(1, true, editable = false) to AfterDenial.Drop,
                    ServerView.Unreadable to AfterDenial.Show,
                    ServerView.Unanswered to AfterDenial.Show,
                )
            for ((server, expected) in table) {
                val editable = (server as? ServerView.Readable)?.editable == true
                val after = { later: LaterChanges ->
                    CountedWrites.after(CountedWrites.classify(undo, server, later), sends = 0, editable)
                }
                withClue("$server") {
                    after(LaterChanges(null)) shouldBe expected
                    after(LaterChanges.of(ItemChange.SetHave("a", false))) shouldBe expected
                }
            }
            val landed = ServerView.Readable(0, null)
            val again = CountedWrites.classify(undo, landed, LaterChanges.of(ItemChange.Delete("a")))
            CountedWrites.after(again, sends = 0, editable = true) shouldBe AfterDenial.Drop // removed again since
        }

        test("an item is removed from this client's delete of it till its next create") {
            val record = ChangeRecord()
            record.removed("l1", "a") shouldBe false
            val changes =
                listOf(
                    ItemChange.SetHave("a", true) to false,
                    ItemChange.Delete("a") to true,
                    ItemChange.SetHave("a", false) to true, // the copy had it again, as the removal was refused
                    ItemChange.Create("a", true) to false,
                    ItemChange.Edit("a") to false,
                    ItemChange.Delete("a") to true,
                )
            for ((change, removed) in changes) {
                record.note("l1", change)
                withClue("$change") { record.removed("l1", "a") shouldBe removed }
            }
            listOf("l1" to "b", "l2" to "a").forEach { (list, item) -> record.removed(list, item) shouldBe false }
        }

        test("an Undo that was not sent yet keeps its adder, one sent again only the caller") {
            for ((adder, resent) in listOf("ann" to "ann", "bob" to null, null to null)) {
                UndoAdder.resent(adder, "ann", sends = 0) shouldBe adder
                for (sends in 1..CountedWrites.MAX_SENDS) UndoAdder.resent(adder, "ann", sends) shouldBe resent
            }
        }
    })
