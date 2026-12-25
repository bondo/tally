package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.DeniedWrite.AccessLost
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Benign
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.ItemRemoved
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.ListFull
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Rejected
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Stale
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Superseded
import dk.bjarkebjarke.tally.domain.list.ItemChange.Create
import dk.bjarkebjarke.tally.domain.list.ItemChange.Delete
import dk.bjarkebjarke.tally.domain.list.ItemChange.Edit
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll

// trace: M2-06
// trace: M2-79.1
// trace: M2-177 LIST-01.8
// trace: M2-322 SYNC-02.6

private val anyChange: Arb<ItemChange> =
    Arb.choice(
        Arb.boolean().map { SetHave("i", it) },
        Arb.constant(Edit("i")),
        Arb.constant(Edit("i", setOf(ItemField.Name))),
        Arb.constant(Delete("i")),
        Arb.boolean().map { Create("i", it) },
    )

/** This client's [changes] after a change, as [ChangeRecord.after] gives them. */
private fun laterOf(changes: List<ItemChange>) =
    LaterChanges(
        changes.lastOrNull(),
        changes.any { it is SetHave },
        changes.filterIsInstance<Edit>().flatMap { it.fields }.toSet(),
        changes.any { it is Delete },
    )

class CountedWritesTest :
    FunSpec({
        // Property: the deltas are the item's change in the view, the list is written for all but an edit (L2), and a
        // change that changes nothing in the view plans no batch (the rules would deny it).
        test("planned deltas equal the change of the view's recount, and a no-op plans nothing") {
            checkAll(anyChange, Arb.boolean().orNull()) { change, have ->
                val after = afterChange(change, have)
                val noop = if (change is Create) have != null else have == null || (change is SetHave && have == after)
                val b = CountedWrites.batch(change, have)
                withClue("$change on $have: $b") {
                    (b == null) shouldBe noop
                    if (b != null) {
                        b.itemCountDelta shouldBe after.exists() - have.exists()
                        b.haveCountDelta shouldBe after.counted() - have.counted()
                        b.writesList shouldBe (change !is Edit)
                        b.countedItem shouldBe (if (change is Edit) null else "i")
                    }
                }
            }
        }

        // L8: 2,000 items per list; the 2,001st add is denied and the UI says the list is full.
        test("a list is full at 2,000 items") {
            CountedWrites.MAX_ITEMS shouldBe 2000
            listOf(0, 1999, 2000, 2001).map(CountedWrites::isFull) shouldBe listOf(false, false, true, true)
        }

        // M2.md L2, SYNC-02: only an unreadable list is access lost; a denial on a readable list never is.
        test("access lost exactly when the list is unreadable") {
            checkAll(
                anyChange,
                Arb.int(-1..1),
                Arb.boolean().orNull(),
                Arb.int(0..2100),
                anyChange.orNull(),
            ) { change, delta, have, count, later ->
                val batch = ItemBatch(change, ItemWrite.Update, 0, delta)
                CountedWrites.classify(batch, ServerView.Unreadable, LaterChanges.of(later)) shouldBe AccessLost
                CountedWrites.classify(batch, ServerView.Readable(count, have), LaterChanges.of(later)) shouldNotBe
                    AccessLost
            }
        }

        // M2-322, property: nothing is known of the list or the item, so a change still wanted is told of as not saved,
        // whatever it is and however often it was sent; one restated since is not.
        test("a denial the server never explained is Rejected and shown, unless superseded") {
            checkAll(anyChange, Arb.boolean().orNull(), Arb.list(anyChange, 0..3)) { change, planned, laters ->
                CountedWrites.batch(change, planned)?.let { batch ->
                    val later = laterOf(laters)
                    val restated =
                        when (change) {
                            is SetHave -> later.have || later.deleted
                            is Edit -> later.deleted || later.fields.containsAll(change.fields)
                            is Delete -> laters.isNotEmpty()
                            is Create -> laters.lastOrNull() is Delete
                        }
                    withClue("$batch, later: $laters") {
                        CountedWrites.classify(batch, ServerView.Unanswered, later) shouldBe
                            if (restated) Superseded else Rejected
                    }
                }
            }
            (1..CountedWrites.MAX_SENDS).map { CountedWrites.after(Rejected, it, editable = false) } shouldBe
                List(CountedWrites.MAX_SENDS) { AfterDenial.Show }
        }

        // Benign: a double tick, untick, delete or Undo. Removed: PLAN 3.2's "this item was removed". Stale: a delete
        // planned before another phone's tick or untick. Rejected: the counts do not explain it (resent once, then
        // dropped). Superseded: this phone changed the item again since, so only ListFull is still shown; a create only
        // by a later delete, as a later tick or edit needs it (a refused Undo, L5, stays Rejected and is resent).
        // M2-79.1: a Rejected tick only by a later tick or delete, a Rejected edit only by a later delete or edits of
        // all its fields; else it is resent and, denied again, told of (V4).
        test("a denial on a readable list, by the batch's view and the server's item and count") {
            checkAll(Arb.boolean(), Arb.list(anyChange, 0..3)) { h, laters ->
                val cases =
                    listOf(
                        Triple(SetHave("i", h) to !h, ServerView.Readable(5, h), Benign),
                        Triple(SetHave("i", h) to !h, ServerView.Readable(5, !h), Rejected),
                        Triple(SetHave("i", h) to !h, ServerView.Readable(5, null), ItemRemoved),
                        Triple(Edit("i") to h, ServerView.Readable(5, h), Rejected),
                        Triple(Edit("i") to h, ServerView.Readable(5, null), ItemRemoved),
                        Triple(Delete("i") to h, ServerView.Readable(5, !h), Stale),
                        Triple(Delete("i") to h, ServerView.Readable(5, h), Rejected),
                        Triple(Delete("i") to h, ServerView.Readable(5, null), Benign),
                        Triple(Create("i", h) to null, ServerView.Readable(2000, !h), Benign),
                        Triple(Create("i", h) to null, ServerView.Readable(2000, null), ListFull),
                        Triple(Create("i", h) to null, ServerView.Readable(2100, null), ListFull),
                        Triple(Create("i", h) to null, ServerView.Readable(1999, null), Rejected),
                    )
                for ((planned, view, kind) in cases) {
                    val batch = CountedWrites.batch(planned.first, planned.second)!!
                    val change = planned.first
                    val restated =
                        laters.any { it is Delete } ||
                            when (change) {
                                is SetHave -> {
                                    laters.any { it is SetHave }
                                }

                                is Edit -> {
                                    laters.filterIsInstance<Edit>().flatMap { it.fields }.containsAll(
                                        change.fields,
                                    )
                                }

                                else -> {
                                    true
                                }
                            }
                    val superseded =
                        when {
                            laters.isEmpty() -> false
                            change is Create -> laters.last() is Delete
                            else -> kind != Rejected || restated
                        }
                    withClue("$batch on $view, later: $laters") {
                        CountedWrites.classify(batch, view, laterOf(laters)) shouldBe
                            if (superseded && kind != ListFull) Superseded else kind
                    }
                }
            }
        }

        // #1137, property: on a list whose schemaVersion is newer than the app knows, a denial is classified as on an
        // editable one, but a Stale delete is Rejected: it is not planned again, so it is dropped and told of (V4).
        test("a denial on a read-only list is classified as on an editable one, but a Stale delete is Rejected") {
            val seen = mutableSetOf<DeniedWrite>()
            checkAll(
                anyChange,
                Arb.boolean().orNull(),
                Arb.boolean().orNull(),
                Arb.int(1998..2001),
                Arb.list(anyChange, 0..2),
            ) { change, planned, have, count, laters ->
                CountedWrites.batch(change, planned)?.let { batch ->
                    val known = CountedWrites.classify(batch, ServerView.Readable(count, have), laterOf(laters))
                    seen += known
                    withClue("$batch, server have $have, later: $laters") {
                        CountedWrites.classify(
                            batch,
                            ServerView.Readable(count, have, editable = false),
                            laterOf(laters),
                        ) shouldBe if (known == Stale) Rejected else known
                    }
                }
            }
            seen shouldBe DeniedWrite.entries.toSet() - AccessLost // else the property checks less than it says
        }

        // M2-79.1: a Rejected edit is resent less the fields this client edited again since; anything else as it is.
        test("a Rejected change is resent less what was changed again since") {
            checkAll(anyChange, Arb.list(anyChange, 0..3)) { change, laters ->
                val later = laterOf(laters)
                CountedWrites.unrestated(change, later) shouldBe
                    if (change is Edit) change.copy(fields = change.fields - later.fields) else change
            }
            CountedWrites.unrestated(Edit("i"), laterOf(listOf(Edit("i", setOf(ItemField.Name))))) shouldBe
                Edit("i", setOf(ItemField.ReleaseYear, ItemField.ReReleaseYear))
        }

        // trace: M2-20.4
        // M2-20.4, property: the held changes planned again on the server's item, one after the other, each count
        // exactly the item's real change from the state the ones before leave (L2: the rules take every batch), a
        // change that changes nothing there sends nothing.
        test("a replay plans each change on the state the ones before it leave") {
            checkAll(Arb.list(anyChange, 0..8), Arb.boolean().orNull()) { changes, have ->
                val batches = CountedWrites.replay(changes, have)
                batches.size shouldBe changes.size
                var server = have
                changes.zip(batches).forEach { (change, batch) ->
                    val after = afterChange(change, server)
                    val unchanged = change is SetHave && server == after
                    val noop = if (change is Create) server != null else server == null || unchanged
                    withClue("$change on $server in $changes from $have: $batch") {
                        (batch == null) shouldBe noop
                        if (batch != null) {
                            batch.change shouldBe change
                            batch.itemCountDelta shouldBe after.exists() - server.exists()
                            batch.haveCountDelta shouldBe after.counted() - server.counted()
                            server = after
                        }
                    }
                }
            }
        }

        // trace: M2-20.4
        // R4-01 of #667: a Save of a name and "I have it" after a refused Undo, replayed on the Undo's resend (x
        // unticked), sends both; on another phone's restore with x ticked, only the edit.
        test("a Save's edit and flip replayed on the restored item") {
            val save = listOf(Edit("x"), SetHave("x", true))
            val edit = ItemBatch(Edit("x"), ItemWrite.Update, 0, 0)
            CountedWrites.replay(save, false) shouldBe
                listOf(edit, ItemBatch(SetHave("x", true), ItemWrite.Update, 0, 1))
            CountedWrites.replay(save, true) shouldBe listOf(edit, null)
            CountedWrites.replay(save, null) shouldBe listOf(null, null)
        }

        // trace: M2-20.4.2
        // R2-01 of #973: two creates of one item give back on one answer: each create's changes are planned on its own
        // have, the oldest create first, and none is dropped. Negative: a change that changes nothing on its create's
        // have is left out; nothing given back plans nothing.
        test("what several found creates give back is planned on each one's own have, the oldest first") {
            val rename = Edit("x", setOf(ItemField.Name))
            val backs =
                listOf(
                    GivenBack(false, listOf("rename" to rename, "tick" to SetHave("x", true))),
                    GivenBack(true, listOf("untick" to SetHave("x", false), "tick again" to SetHave("x", true))),
                )
            CountedWrites.replayed(backs) shouldBe
                listOf(
                    "rename" to ItemBatch(rename, ItemWrite.Update, 0, 0),
                    "tick" to ItemBatch(SetHave("x", true), ItemWrite.Update, 0, 1),
                    "untick" to ItemBatch(SetHave("x", false), ItemWrite.Update, 0, -1),
                    "tick again" to ItemBatch(SetHave("x", true), ItemWrite.Update, 0, 1),
                )
            CountedWrites.replayed(listOf(GivenBack(true, listOf("tick" to SetHave("x", true))))) shouldBe emptyList()
            CountedWrites.replayed(emptyList<GivenBack<String>>()) shouldBe emptyList()
        }

        // trace: M2-192
        // Property: of the held ticks and edits given back only what no later change of the item changed again is sent,
        // also a change made after they were taken out to be given back, whatever is held and whatever is not.
        test("a give-back leaves out what was changed again since") {
            val updates = Arb.bind(anyChange, Arb.boolean()) { change, held -> change to held }
            checkAll(Arb.list(updates, 0..8), Arb.boolean()) { made, have ->
                val changes = made.map { it.first }.filter { it is SetHave || it is Edit }
                val held = changes.indices.filter { made[it].second }
                val expected =
                    held.mapNotNull { i ->
                        val change = changes[i]
                        val since = changes.drop(i + 1)
                        val fields = since.filterIsInstance<Edit>().flatMap { it.fields }.toSet()
                        val left = if (change is Edit) change.copy(fields = change.fields - fields) else change
                        val gone = if (left is Edit) left.fields.isEmpty() else since.any { it is SetHave }
                        (i to left).takeUnless { gone || (left is SetHave && left.have == have) }
                    }
                val back = GivenBack(have, held.map { it to changes[it] })
                withClue("held $held of $changes on $have") {
                    CountedWrites
                        .replayed(listOf(back)) { laterOf(changes.drop(it + 1)) }
                        .map { (i, batch) -> i to batch.change } shouldBe expected
                }
            }
        }

        // trace: M2-192
        // An item deleted since keeps its held rename: an Undo may have brought it back, and it is denied otherwise.
        test("a give-back is not dropped for a later delete") {
            val back = GivenBack(false, listOf("rename" to Edit("x", setOf(ItemField.Name))))
            CountedWrites.replayed(listOf(back)) { laterOf(listOf(Delete("x"))) }.map { it.first } shouldBe
                listOf("rename")
        }
    })
