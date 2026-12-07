package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.set
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val ids = Arb.string(1..8)

/** M2-26 (L18, privacy Q13): the last-opened times are app-private, pruned to visible lists, gone at sign-out. */
@OptIn(ExperimentalCoroutinesApi::class)
class LastOpenedLocalUserDataTest :
    FunSpec({
        test("clear: the phone's data, then the times only after a clear that worked; false if either failed") {
            checkAll(Arb.boolean(), Arb.boolean(), Arb.set(ids, 0..5)) { clearFails, deleteFails, opened ->
                val steps = mutableListOf<String>()
                val store = FakeLastOpenedStore(opened.associateWith { 7L }, deleteFails = deleteFails, steps = steps)
                val userData = LastOpenedLocalUserData(FakeLocalUserData(clearFails = clearFails, steps = steps), store)

                userData.clear() shouldBe (!clearFails && !deleteFails)

                steps shouldBe listOf("clear", "cleared") + listOfNotNull("clearLastOpened".takeUnless { clearFails })
                store.times shouldBe if (clearFails || deleteFails) opened.associateWith { 7L } else emptyMap()
            }
        }

        test("a sign-out Firebase made by itself leaves no entry (SignedOutCleanup)") {
            runTest {
                val store = FakeLastOpenedStore(mapOf("groceries" to 5L))
                val session = FakeSessionState(signedIn = true)
                SignedOutCleanup(session, LastOpenedLocalUserData(FakeLocalUserData(), store), backgroundScope).start()
                runCurrent()
                store.times shouldBe mapOf("groceries" to 5L)

                session.signedIn = false
                runCurrent()

                store.times shouldBe emptyMap()
            }
        }

        test("opening a list keeps the latest time per list; pruning keeps exactly the visible lists") {
            checkAll(Arb.list(Arb.int(0..4).map { "list$it" }, 0..8), Arb.set(Arb.int(0..4).map { "list$it" }, 0..5)) {
                opens,
                visible,
                ->
                val store = FakeLastOpenedStore()
                opens.forEachIndexed { at, id -> store.save(id, at.toLong()) shouldBe true }
                store.times shouldBe opens.withIndex().associate { (at, id) -> id to at.toLong() }

                store.retain(visible) shouldBe true

                store.times.keys shouldBe opens.toSet().intersect(visible)
                store.all() shouldBe store.times
            }
        }

        test("a failed write changes nothing") {
            checkAll(Arb.long(), Arb.set(ids, 0..4)) { at, existing ->
                val store = FakeLastOpenedStore(existing.associateWith { 1L }, writeFails = true)
                store.save("new", at) shouldBe false
                store.retain(emptySet()) shouldBe false
                store.times shouldBe existing.associateWith { 1L }
            }
        }
    })
