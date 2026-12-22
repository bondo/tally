package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-128 SYNC-02.4 SYNC-02.5 SYNC-02.6

private val CREATE = ListChange.Create(ListKind.PLAIN, "Food")
private val RENAME = ListChange.Rename("Groceries")
private val ids = Arb.element("l1", "l2")
private val names = Arb.element("Food", "Groceries", "Films")

/** Why a denied write of a list doc was denied (M2-128), and what a create is sent again as. */
class ListChangesTest :
    FunSpec({
        test("a denied create is rejected while the server has no such list, and benign when it has") {
            val changes = ListChanges()
            val n = changes.note("l1", CREATE.name)
            changes.classify("l1", n, CREATE, null) shouldBe DeniedWrite.Rejected
            changes.classify("l1", n, CREATE, "Food") shouldBe DeniedWrite.Benign
        }

        test("a denied rename is rejected, benign under that name, and the list lost when it cannot be read") {
            val changes = ListChanges()
            val n = changes.note("l1", RENAME.name)
            changes.classify("l1", n, RENAME, "Food") shouldBe DeniedWrite.Rejected
            changes.classify("l1", n, RENAME, "Groceries") shouldBe DeniedWrite.Benign
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.AccessLost
        }

        test("a rename renamed again is superseded on a readable list only") {
            val changes = ListChanges()
            val n = changes.note("l1", RENAME.name)
            changes.note("l1", "Films")
            changes.classify("l1", n, RENAME, "Food") shouldBe DeniedWrite.Superseded
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.AccessLost
        }

        test("a create renamed after it is still rejected, and is sent again under the last name") {
            val changes = ListChanges()
            val n = changes.note("l1", CREATE.name)
            changes.again("l1", CREATE) shouldBe CREATE
            changes.note("l1", "Groceries")
            changes.note("l1", "Films")
            changes.classify("l1", n, CREATE, null) shouldBe DeniedWrite.Rejected
            changes.again("l1", CREATE) shouldBe CREATE.copy(name = "Films")
            changes.again("l1", RENAME) shouldBe RENAME
        }

        test("a rename of a list whose create was denied is told of by the create alone, until the create lands") {
            val changes = ListChanges()
            changes.note("l1", CREATE.name)
            val n = changes.note("l1", RENAME.name)
            changes.createAnswered("l1", denied = true)
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.Superseded
            changes.classify("l1", n, RENAME, "Food") shouldBe DeniedWrite.Rejected
            changes.classify("l2", n, RENAME, null) shouldBe DeniedWrite.AccessLost
            changes.createAnswered("l1", denied = false)
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.AccessLost
        }

        // Property: nothing is sent again or told of a list this client deleted afterwards, whatever the server holds,
        // and changes of other lists never matter.
        test("a change of a list deleted afterwards is superseded, whatever was noted of other lists") {
            checkAll(Arb.list(Arb.pair(ids, names.orNull()), 1..12), names.orNull()) { noted, server ->
                val changes = ListChanges()
                val numbers = noted.map { (id, name) -> changes.note(id, name) }
                numbers shouldBe numbers.sorted().distinct()
                noted.forEachIndexed { i, (id, name) ->
                    if (name == null) return@forEachIndexed
                    val last = noted.drop(i + 1).lastOrNull { it.first == id }
                    val kind = changes.classify(id, numbers[i], ListChange.Rename(name), server)
                    (kind == DeniedWrite.Superseded) shouldBe
                        (last != null && (last.second == null || (server != null && server != name)))
                }
            }
        }
    })
