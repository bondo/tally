package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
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
        // Property (M2.md L5, PLAN 3.2): an Undo writes the original adder or null, never another uid; the original
        // where the rules can take it on the phone's view of the list (the caller, the list's creator, anyone on a
        // shared list, whose membership only the rules can check), null on a private list for anyone else.
        test("an Undo keeps the original adder only where the rules can take it, else null") {
            val uid = Arb.element("ann", "bob", "cat")
            checkAll(uid.orNull(), uid, uid.orNull(), Arb.element("home").orNull()) { adder, caller, creator, shared ->
                val kept = adder != null && (adder == caller || adder == creator || shared != null)
                withClue("$adder by $caller on $creator's list shared with $shared") {
                    UndoAdder.of(adder, caller, list(creator, shared)) shouldBe if (kept) adder else null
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
