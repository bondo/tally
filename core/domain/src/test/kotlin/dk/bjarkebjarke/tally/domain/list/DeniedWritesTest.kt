package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll

// trace: M2-20.2 SYNC-02.3 SYNC-02.4

private val anyNoted: Arb<Pair<String, ItemChange>> =
    Arb.bind(Arb.element("l1", "l2"), Arb.element("a", "b", "c"), Arb.int(0..3), Arb.boolean()) { list, id, kind, b ->
        list to
            when (kind) {
                0 -> ItemChange.SetHave(id, b)
                1 -> ItemChange.Edit(id)
                2 -> ItemChange.Delete(id)
                else -> ItemChange.Create(id, b)
            }
    }

/** What follows a denial of [kind] after [sends] sends, as M2.md L2 says, written out apart from the code. */
private fun expectedAfter(
    kind: DeniedWrite,
    sends: Int,
): AfterDenial {
    val resend =
        (kind == DeniedWrite.Stale && sends < CountedWrites.MAX_SENDS) || (kind == DeniedWrite.Rejected && sends == 1)
    val show = kind in setOf(DeniedWrite.ItemRemoved, DeniedWrite.ListFull, DeniedWrite.AccessLost)
    return if (resend) {
        AfterDenial.Resend
    } else if (show) {
        AfterDenial.Show
    } else {
        AfterDenial.Drop
    }
}

class DeniedWritesTest :
    FunSpec({
        // Property: the later change of a denied one is the last change of the same item (list and id) noted after it,
        // whatever was noted for other items; none when nothing of that item was noted after it.
        test("the later change of a noted change is the last one of its item noted after it") {
            checkAll(Arb.list(anyNoted, 1..20)) { noted ->
                val record = ChangeRecord()
                val numbers = noted.map { (list, change) -> record.note(list, change) }
                noted.forEachIndexed { i, (list, change) ->
                    val expected =
                        noted
                            .drop(i + 1)
                            .lastOrNull { it.first == list && it.second.itemId == change.itemId }
                            ?.second
                    withClue("$i of $noted") { record.later(list, change.itemId, numbers[i]) shouldBe expected }
                }
            }
        }

        test("numbers grow, and an item never noted has no later change") {
            val record = ChangeRecord()
            val first = record.note("l1", ItemChange.SetHave("a", true))
            val second = record.note("l1", ItemChange.Delete("a"))
            (second > first) shouldBe true
            record.later("l1", "b", 0) shouldBe null
            record.later("l2", "a", 0) shouldBe null
            record.later("l1", "a", second) shouldBe null
        }

        // Property: what follows each kind (M2.md L2): Benign and Superseded nothing; ItemRemoved, ListFull and
        // AccessLost a message; Stale a resend while sends < MAX_SENDS; Rejected one resend, on its first send only.
        test("each kind is dropped, shown or resent, and a resend is bounded") {
            checkAll(Arb.enum<DeniedWrite>(), Arb.int(1..6)) { kind, sends ->
                withClue("$kind after $sends sends") {
                    CountedWrites.after(kind, sends) shouldBe
                        expectedAfter(kind, sends)
                }
            }
        }

        test("a Rejected batch is resent once and a Stale one at most MAX_SENDS - 1 times") {
            CountedWrites.MAX_SENDS shouldBe 3
            CountedWrites.after(DeniedWrite.Rejected, 1) shouldBe AfterDenial.Resend
            CountedWrites.after(DeniedWrite.Rejected, 2) shouldBe AfterDenial.Drop
            CountedWrites.after(DeniedWrite.Stale, 2) shouldBe AfterDenial.Resend
            CountedWrites.after(DeniedWrite.Stale, 3) shouldBe AfterDenial.Drop
        }

        // L5: a Rejected create is resent with the caller's own uid, which the rules always take, and else with null:
        // an Undo naming a former member is denied, and its resend writes no adder.
        test("a Rejected create is resent with the caller's own adder or none") {
            val uid = Arb.element("ann", "bob")
            checkAll(uid.orNull(), uid) { adder, caller ->
                UndoAdder.resent(adder, caller) shouldBe adder?.takeIf { it == caller }
            }
            UndoAdder.resent("bob", "ann") shouldBe null
            UndoAdder.resent("ann", "ann") shouldBe "ann"
        }
    })
