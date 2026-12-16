package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-18.1

/** M2.md L19: a listener's latest `hasPendingWrites` picks wireframe 39 for the sign-out question. */
class UnsentChangesTest :
    FunSpec({
        test("nothing seen before any listener reports") { UnsentChanges().seen shouldBe false }

        test("a listener's pending snapshot is seen until its next snapshot has none") {
            val unsent = UnsentChanges()
            unsent.report("overview", true)
            unsent.seen shouldBe true
            unsent.report("overview", false)
            unsent.seen shouldBe false
        }

        test("one listener without pending writes does not hide another's") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.report("b", false)
            unsent.seen shouldBe true
        }

        test("a detached listener keeps the pending write it saw: no later snapshot can report it sent (L19)") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.detach("a")
            unsent.seen shouldBe true
        }

        test("a detached listener whose last snapshot had no pending write no longer counts") {
            val unsent = UnsentChanges()
            unsent.report("a", false)
            unsent.detach("a")
            unsent.seen shouldBe false
        }

        test("a listener that attaches again under the name reports over what it saw before") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.detach("a")
            unsent.report("a", false)
            unsent.seen shouldBe false
        }

        test("detaching an unknown listener changes nothing") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.detach("zz")
            unsent.seen shouldBe true
        }

        test("clear forgets every listener (sign-out deleted the copy)") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.clear()
            unsent.seen shouldBe false
        }

        test("seen is true exactly when the latest report of some listener was pending") {
            checkAll(Arb.list(Arb.pair(Arb.int(0..3), Arb.boolean()), 0..12)) { reports ->
                val unsent = UnsentChanges()
                reports.forEach { (id, pending) -> unsent.report("l$id", pending) }
                unsent.seen shouldBe reports.groupBy { it.first }.values.any { it.last().second }
            }
        }

        // M2-35.1: the banner follows the same state as a flow.
        test("the updates flow follows seen: report, detach and clear") {
            val unsent = UnsentChanges()
            unsent.updates.value shouldBe false
            unsent.report("a", true)
            unsent.updates.value shouldBe true
            unsent.detach("a")
            unsent.updates.value shouldBe true
            unsent.report("a", false)
            unsent.detach("a")
            unsent.updates.value shouldBe false
            unsent.report("b", true)
            unsent.clear()
            unsent.updates.value shouldBe false
        }
    })
