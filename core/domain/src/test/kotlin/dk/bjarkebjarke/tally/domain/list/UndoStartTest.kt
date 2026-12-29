package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M2-379 ITEM-03.1
// trace: M2-363 ITEM-03.1

/** The Undo of a removal's snackbar: what it does at the tap, and once it has read the server. */
class UndoStartTest :
    FunSpec({
        test("an Undo sends, checks the server first or writes nothing, and only one that sends finds the list full") {
            val either = listOf(false, true)
            for (back in either) {
                for (removed in either) {
                    for (full in either) {
                        val expected =
                            when {
                                back -> if (removed) UndoStart.Check else UndoStart.Nothing
                                else -> if (full) UndoStart.Full else UndoStart.Send
                            }
                        withClue("back: $back, removed: $removed, full: $full") {
                            CountedWrites.undo(back, undone = false, removed, full) shouldBe expected
                            CountedWrites.undo(back, undone = true, removed, full) shouldBe UndoStart.Nothing
                        }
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
