package dk.bjarkebjarke.tally.domain.config

import dk.bjarkebjarke.tally.testing.FakeMinVersionRemote
import dk.bjarkebjarke.tally.testing.FakeMinVersionStore
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val INSTALLED = 27L

/** What the gate says in the end: after the stored minimum's answer, the fetched one's. */
private suspend fun MinVersionGate.answer() = updateRequired().toList().last()

// trace: M1-27 START-01.2 START-01.3 START-01.4
// trace: M2-45 START-01.3 START-01.4 START-01.5
@OptIn(ExperimentalCoroutinesApi::class)
class MinVersionTest :
    FunSpec({
        test("an app below the minimum must update, equal or above must not (START-01)") {
            checkAll(Arb.long(0L..1_000_000L), Arb.long(0L..1_000_000L)) { installed, min ->
                updateRequired(installed, min) shouldBe (installed < min)
            }
        }

        test("no minimum never requires an update") {
            checkAll(Arb.long(0L..1_000_000L)) { installed -> updateRequired(installed, null) shouldBe false }
        }

        test("below, equal and above the fetched minimum") {
            val store = FakeMinVersionStore()
            MinVersionGate(FakeMinVersionRemote(INSTALLED + 1), store, INSTALLED).answer() shouldBe true
            MinVersionGate(FakeMinVersionRemote(INSTALLED), store, INSTALLED).answer() shouldBe false
            MinVersionGate(FakeMinVersionRemote(INSTALLED - 1), store, INSTALLED).answer() shouldBe
                false
        }

        test("a fetched minimum is remembered for the next offline start") {
            runTest {
                val store = FakeMinVersionStore()
                MinVersionGate(FakeMinVersionRemote(INSTALLED + 1), store, INSTALLED).answer()
                store.last() shouldBe INSTALLED + 1
            }
        }

        test("a document without a minimum clears the gate and the remembered value") {
            val store = FakeMinVersionStore(INSTALLED + 1)
            MinVersionGate(FakeMinVersionRemote(null), store, INSTALLED).answer() shouldBe false
            store.value shouldBe null
        }

        test("offline with a remembered minimum uses it") {
            MinVersionGate(FakeMinVersionRemote.offline(), FakeMinVersionStore(INSTALLED + 1), INSTALLED)
                .answer() shouldBe true
            MinVersionGate(FakeMinVersionRemote.offline(), FakeMinVersionStore(INSTALLED), INSTALLED)
                .answer() shouldBe false
        }

        test("offline without a remembered minimum starts normally: the gate fails open") {
            MinVersionGate(FakeMinVersionRemote.offline(), FakeMinVersionStore(), INSTALLED)
                .answer() shouldBe false
        }

        // M2-45: the stored minimum answers first, then the fetched one; offline the stored one stands.
        test("the gate says what the stored minimum says, then what the fetched one says") {
            val minimums = Arb.long(INSTALLED - 2..INSTALLED + 2).orNull()
            checkAll(minimums, minimums, Arb.boolean()) { stored, fetched, online ->
                val remote = if (online) FakeMinVersionRemote(fetched) else FakeMinVersionRemote.offline()
                val seen = MinVersionGate(remote, FakeMinVersionStore(stored), INSTALLED).updateRequired().toList()
                val after = if (online) fetched else stored
                seen shouldBe listOf(updateRequired(INSTALLED, stored), updateRequired(INSTALLED, after))
            }
        }

        test("the stored minimum answers without waiting for a fetch that never answers") {
            checkAll(Arb.long(INSTALLED - 2..INSTALLED + 2).orNull()) { stored ->
                runTest {
                    val gate =
                        MinVersionGate(FakeMinVersionRemote.hanging(), FakeMinVersionStore(stored), INSTALLED)
                    gate.updateRequired().first() shouldBe updateRequired(INSTALLED, stored)
                    currentTime shouldBe 0L
                }
            }
        }

        // M2-45: whoever must not disturb the config read (the signed-out cleanup) waits for it, not for an answer.
        test("the first read has ended once the fetch has, not at the stored minimum's answer") {
            runTest {
                val gate = MinVersionGate(FakeMinVersionRemote.hanging(), FakeMinVersionStore(), INSTALLED)
                val reading = launch { gate.updateRequired().collect {} }
                val waiting = launch { gate.firstRead() }
                runCurrent()
                waiting.isCompleted shouldBe false
                advanceUntilIdle()
                waiting.isCompleted shouldBe true
                reading.isCompleted shouldBe true
            }
        }

        test("a fetch that never answers falls back to the remembered value after the timeout") {
            runTest {
                MinVersionGate(FakeMinVersionRemote.hanging(), FakeMinVersionStore(INSTALLED + 1), INSTALLED)
                    .answer() shouldBe true
                MinVersionGate(FakeMinVersionRemote.hanging(), FakeMinVersionStore(), INSTALLED)
                    .answer() shouldBe false
            }
        }
    })
