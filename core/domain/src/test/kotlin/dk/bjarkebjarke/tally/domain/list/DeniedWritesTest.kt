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

// trace: M2-20.2
// trace: M2-79.1
// trace: M2-177 LIST-01.8
// trace: M2-322
// trace: M3-26 ITEM-06.3 ITEM-07.1

private val anyNoted: Arb<Pair<String, ItemChange>> =
    Arb.bind(Arb.element("l1", "l2"), Arb.element("a", "b", "c"), Arb.int(0..3), Arb.boolean()) { list, id, kind, b ->
        list to
            when (kind) {
                0 -> ItemChange.SetHave(id, b)
                1 -> ItemChange.Edit(id, if (b) ItemField.entries.toSet() else setOf(ItemField.Name))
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
    val show =
        kind in setOf(DeniedWrite.ItemRemoved, DeniedWrite.ListFull, DeniedWrite.AccessLost) ||
            (kind == DeniedWrite.Rejected && sends > 1)
    return when {
        resend -> AfterDenial.Resend
        show -> AfterDenial.Show
        else -> AfterDenial.Drop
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

        // M2-79.1, property: after a noted change, whether its item was ticked, which fields were edited and whether it
        // was deleted by the changes noted after it, with the last of them.
        test("the changes after a noted change are those of its item noted after it") {
            checkAll(Arb.list(anyNoted, 1..20)) { noted ->
                val record = ChangeRecord()
                val numbers = noted.map { (list, change) -> record.note(list, change) }
                noted.forEachIndexed { i, (list, change) ->
                    val after = noted.drop(i + 1).filter { it.first == list && it.second.itemId == change.itemId }
                    val changes = after.map { it.second }
                    val expected =
                        LaterChanges(
                            changes.lastOrNull(),
                            changes.any { it is ItemChange.SetHave },
                            changes.filterIsInstance<ItemChange.Edit>().flatMap { it.fields }.toSet(),
                            changes.any { it is ItemChange.Delete },
                        )
                    withClue("$i of $noted") { record.after(list, change.itemId, numbers[i]) shouldBe expected }
                }
            }
        }

        // Property: what follows each kind (M2.md L2): Benign and Superseded nothing; ItemRemoved, ListFull and
        // AccessLost a message; Stale a resend while sends < MAX_SENDS; Rejected one resend, on its first send only,
        // and a message once that resend (or a later send) is denied again: the change is dropped (V4, M2-79).
        test("each kind is dropped, shown or resent, and a resend is bounded") {
            CountedWrites.MAX_SENDS shouldBe 3 // a Stale batch is resent twice at most
            checkAll(Arb.enum<DeniedWrite>(), Arb.int(1..6)) { kind, sends ->
                withClue("$kind after $sends sends") {
                    CountedWrites.after(kind, sends, editable = true) shouldBe
                        expectedAfter(kind, sends)
                }
            }
        }

        // #1137, property: on a list read-only for this app nothing is resent, whatever the kind and however often it
        // was sent; a Rejected change is told of at once, every other kind is followed as after its last send.
        test("no kind is resent to a read-only list, and a Rejected change is told of at once") {
            checkAll(Arb.enum<DeniedWrite>(), Arb.int(1..6)) { kind, sends ->
                withClue("$kind after $sends sends") {
                    CountedWrites.after(kind, sends, editable = false) shouldBe
                        expectedAfter(kind, CountedWrites.MAX_SENDS)
                }
            }
            CountedWrites.after(DeniedWrite.Rejected, 1, editable = false) shouldBe AfterDenial.Show
            CountedWrites.after(DeniedWrite.Stale, 1, editable = false) shouldBe AfterDenial.Drop
        }

        // M2-322, property: a tick or delete Rejected late may be one the server held when it denied it and lost since.
        test("a tick or delete Rejected by a late read is told of and not resent, all else is followed as ever") {
            checkAll(Arb.enum<DeniedWrite>(), Arb.int(1..6), anyNoted) { kind, sends, (_, change) ->
                val takenBack = change is ItemChange.SetHave || change is ItemChange.Delete
                withClue("$kind of $change after $sends sends") {
                    CountedWrites.after(kind, sends, editable = true, late = change) shouldBe
                        if (kind == DeniedWrite.Rejected && takenBack) AfterDenial.Show else expectedAfter(kind, sends)
                }
            }
        }

        // M3-26 (U-01 of code review 4), property: M3.md H4, Refused, whether Stale or Rejected.
        test("the delete of an Undo or Redo is never resent, and is told of when the item stays") {
            checkAll(Arb.enum<DeniedWrite>(), Arb.int(1..6), Arb.boolean()) { kind, sends, editable ->
                val stays = kind == DeniedWrite.Stale || kind == DeniedWrite.Rejected
                val late = ItemChange.Delete("a").takeIf { sends % 2 == 0 }
                withClue("$kind after $sends sends, editable: $editable") {
                    CountedWrites.after(kind, sends, editable, late, stepped = true) shouldBe
                        if (stays) AfterDenial.Show else expectedAfter(kind, sends)
                }
            }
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
