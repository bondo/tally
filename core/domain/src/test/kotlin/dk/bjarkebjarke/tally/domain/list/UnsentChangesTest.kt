package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// trace: M2-18.1

/** M2.md L19: a listener's latest `hasPendingWrites` picks wireframe 39 for the sign-out question. */
@OptIn(ExperimentalCoroutinesApi::class)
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

        // M2-35.1 R1-01: a kept detached write ends once Firestore has sent it, or the bar would stay for ever.
        test("detach says whether it kept a pending write") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.report("b", false)
            unsent.detach("a") shouldBe true
            unsent.detach("b") shouldBe false
            unsent.detach("never") shouldBe false
        }

        test("settle drops the kept detached writes once they are sent: seen and updates both go") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.detach("a")
            unsent.settle(unsent.detachedNames())
            unsent.seen shouldBe false
            unsent.updates.value shouldBe false
        }

        test("settle leaves a write of an attached listener, and one of a listener that attached again") {
            val unsent = UnsentChanges()
            unsent.report("attached", true)
            unsent.report("again", true)
            unsent.report("gone", true)
            unsent.detach("again")
            unsent.detach("gone")
            unsent.report("again", true)
            unsent.settle(unsent.detachedNames())
            unsent.seen shouldBe true
            unsent.report("attached", false)
            unsent.seen shouldBe true // "again" is still pending
            unsent.report("again", false)
            unsent.seen shouldBe false
        }

        // R2-07: a wait covers what was queued when it started, not a listener that left after.
        test("settle of an older snapshot leaves a listener that detached later") {
            val unsent = UnsentChanges()
            unsent.report("a", true)
            unsent.report("b", true)
            unsent.detach("a")
            val first = unsent.detachedNames()
            unsent.detach("b")
            unsent.settle(first)
            unsent.seen shouldBe true
            unsent.settle(unsent.detachedNames())
            unsent.seen shouldBe false
        }

        // R2-09: the wait Firestore answers decides; a failed wait (user changed, instance ended) keeps the write.
        test("detachUntilSent settles when the wait says sent, and keeps the write when it fails") {
            runTest {
                val unsent = UnsentChanges()
                unsent.report("sent", true)
                unsent.report("failed", true)
                unsent.detachUntilSent("failed", backgroundScope) { false }
                runCurrent()
                unsent.seen shouldBe true
                unsent.detachUntilSent("sent", backgroundScope) { true }
                runCurrent()
                // The second wait started after the first listener's writes were queued, so it covers them too.
                unsent.seen shouldBe false
            }
        }

        test("detachUntilSent does not wait for a listener that had nothing pending") {
            runTest {
                val unsent = UnsentChanges()
                unsent.report("clean", false)
                var asked = false
                unsent.detachUntilSent("clean", backgroundScope) { true.also { asked = true } }
                runCurrent()
                asked shouldBe false
            }
        }
    })
