package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

private fun list(
    createdBy: String?,
    sharedWith: String?,
) = TallyList("l", ListKind.PLAIN, "L", createdBy, sharedWith, Instant.EPOCH, Instant.EPOCH, 1, 0)

// trace: M2-20.3 ITEM-03.1
class UndoAdderTest :
    FunSpec({
        // Properties (M2.md L5, PLAN 3.2), each against what the rules' addedBy takes, not the code's own condition: an
        // Undo writes the original adder or null, never another uid; the caller's and the list creator's uid always
        // come back; on a shared list any adder is sent (only the rules can check membership); on a private list an
        // adder comes back only when the rules take it without a membership call.
        val uid = Arb.element("ann", "bob", "cat")
        test("an Undo writes the original adder or null, never another uid") {
            checkAll(uid.orNull(), uid, uid.orNull(), Arb.element("home").orNull()) { adder, caller, creator, shared ->
                UndoAdder.of(adder, caller, list(creator, shared)) shouldBeIn listOf(adder, null)
            }
        }

        test("the caller's own and the list creator's uid always come back") {
            checkAll(uid, uid.orNull(), Arb.element("home").orNull()) { caller, creator, shared ->
                UndoAdder.of(caller, caller, list(creator, shared)) shouldBe caller
                creator?.let { UndoAdder.of(it, caller, list(it, shared)) shouldBe it }
            }
        }

        test("on a shared list any adder is sent; on a private one only what the rules take without a call") {
            checkAll(uid.orNull(), uid, uid.orNull()) { adder, caller, creator ->
                withClue("$adder by $caller on $creator's list") {
                    UndoAdder.of(adder, caller, list(creator, "home")) shouldBe adder
                    val kept = UndoAdder.of(adder, caller, list(creator, null))
                    if (kept != null) setOf(caller, creator) shouldContain kept
                }
            }
        }

        test("a former member's item on a list that is private again comes back without an adder") {
            UndoAdder.of("bob", "ann", list("ann", null)) shouldBe null
            UndoAdder.of("bob", "ann", list("ann", "home")) shouldBe "bob"
            UndoAdder.of("ann", "bob", list("ann", null)) shouldBe "ann"
            UndoAdder.of("bob", "bob", list("ann", null)) shouldBe "bob"
            UndoAdder.of(null, "bob", list("ann", "home")) shouldBe null
        }
    })
