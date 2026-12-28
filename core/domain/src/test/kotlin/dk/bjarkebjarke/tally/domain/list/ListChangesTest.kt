package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-128.2 SYNC-02.5 SYNC-02.6
// trace: M2-128

private val CREATE = ListChange("Food", ListKind.PLAIN)
private val RENAME = ListChange("Groceries")
private val ids = Arb.element("l1", "l2")
private val names = Arb.element("Food", "Groceries", "Films")

/** Why a denied write of a list doc was denied (M2-128.2), and what a create is sent again as. */
class ListChangesTest :
    FunSpec({
        // trace: M2-128.4.2.2.3 LIST-03.1
        test("a denied create is rejected while the server has no such list, and sent again under the last name") {
            val changes = ListChanges()
            val n = changes.note("l1", CREATE.name)
            changes.again("l1", CREATE) shouldBe CREATE
            changes.classify("l1", n, CREATE, null) shouldBe DeniedWrite.Rejected
            changes.classify("l1", n, CREATE, "Food") shouldBe DeniedWrite.Benign
            changes.note("l1", "Groceries")
            changes.note("l1", "Films")
            changes.classify("l1", n, CREATE, null) shouldBe DeniedWrite.Rejected
            changes.again("l1", CREATE) shouldBe CREATE.copy(name = "Films")
            changes.again("l1", RENAME) shouldBe RENAME
            changes.again("l2", CREATE) shouldBe CREATE
            changes.note("l1", null) // deleted since: neither sent again nor told of
            changes.classify("l1", n, CREATE, null) shouldBe DeniedWrite.Superseded
            changes.classify("l1", n, CREATE, "Food") shouldBe DeniedWrite.Superseded
        }

        test("a denied rename is rejected, benign under that name, superseded by another, or its list is lost") {
            val changes = ListChanges()
            val n = changes.note("l1", RENAME.name)
            changes.classify("l1", n, RENAME, "Food") shouldBe DeniedWrite.Rejected
            changes.classify("l1", n, RENAME, "Groceries") shouldBe DeniedWrite.Benign
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.AccessLost
            changes.note("l1", "Films")
            changes.classify("l1", n, RENAME, "Food") shouldBe DeniedWrite.Superseded
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.AccessLost
        }

        // trace: M2-128.2.1
        test("a rename of a list whose create was denied is told of by the create alone, until the create lands") {
            val changes = ListChanges()
            changes.note("l1", CREATE.name)
            val n = changes.note("l1", RENAME.name)
            changes.createAnswered("l1", denied = true)
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.Superseded
            changes.classify("l1", n, RENAME, "Food") shouldBe DeniedWrite.Rejected
            changes.classify("l2", n, RENAME, null) shouldBe DeniedWrite.AccessLost
            changes.createAnswered("l1", denied = false)
            changes.classify("l1", n, RENAME, null) shouldBe DeniedWrite.Superseded // read back before it landed
            val after = changes.note("l1", RENAME.name)
            changes.createAnswered("l1", denied = false) // a later read-back that found the list
            changes.classify("l1", after, RENAME, null) shouldBe DeniedWrite.AccessLost
            val other = changes.note("l2", RENAME.name)
            changes.createAnswered("l2", denied = false) // never denied
            changes.classify("l2", other, RENAME, null) shouldBe DeniedWrite.AccessLost
        }

        // trace: M2-322
        test("a denied change of a list the server never answered for is rejected, not lost, unless superseded") {
            val changes = ListChanges()
            val create = changes.note("l1", CREATE.name)
            val early = changes.note("l1", RENAME.name)
            changes.createAnswered("l1", denied = true)
            changes.classify("l1", create, CREATE, null, answered = false) shouldBe DeniedWrite.Rejected
            // Left to the create, which is sent again under that name or told of.
            changes.classify("l1", early, RENAME, null, answered = false) shouldBe DeniedWrite.Superseded
            val rename = changes.note("l2", RENAME.name)
            changes.classify("l2", rename, RENAME, null, answered = false) shouldBe DeniedWrite.Rejected
            changes.note("l2", "Films")
            changes.classify("l2", rename, RENAME, null, answered = false) shouldBe DeniedWrite.Superseded
            listOf("l1", "l2").forEach { changes.note(it, null) }
            changes.classify("l1", create, CREATE, null, answered = false) shouldBe DeniedWrite.Superseded
            changes.classify("l2", rename, RENAME, null, answered = false) shouldBe DeniedWrite.Superseded
        }

        // trace: M2-128.4.1
        test("a list is deleted here from its delete on, and only that list, also when its create is denied later") {
            val changes = ListChanges()
            changes.deleted("l1") shouldBe false // never noted
            changes.note("l1", CREATE.name)
            changes.note("l2", CREATE.name)
            changes.deleted("l1") shouldBe false
            changes.note("l1", null)
            changes.createAnswered("l1", denied = true)
            changes.deleted("l1") shouldBe true
            changes.deleted("l2") shouldBe false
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
                    val kind = changes.classify(id, numbers[i], ListChange(name), server)
                    (kind == DeniedWrite.Superseded) shouldBe
                        (last != null && (last.second == null || (server != null && server != name)))
                }
            }
        }
    })
