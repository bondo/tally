package dk.bjarkebjarke.tally.domain.start

import dk.bjarkebjarke.tally.domain.config.MinVersionGate
import dk.bjarkebjarke.tally.domain.config.MinVersionRemote
import dk.bjarkebjarke.tally.domain.config.updateRequired
import dk.bjarkebjarke.tally.testing.FakeMinVersionStore
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val INSTALLED = 27L

// trace: M2-79.2
// trace: M2-45
@OptIn(ExperimentalCoroutinesApi::class)
class UpdateRechecksTest :
    FunSpec({
        // Property: whatever the live minimum becomes, each ask reads it again, so the gate says what it says now. Each
        // read says the stored answer first (M2-45), so only the changes are passed on.
        test("the gate is read at first and again at each ask") {
            checkAll(Arb.list(Arb.long(INSTALLED - 2..INSTALLED + 2), 1..5)) { minimums ->
                runTest {
                    var live = minimums.first()
                    var reads = 0
                    val remote = MinVersionRemote { Result.success(live).also { reads++ } }
                    val rechecks = UpdateRechecks()
                    val gate = rechecks.rechecked(MinVersionGate(remote, FakeMinVersionStore(), INSTALLED))
                    val seen = mutableListOf<Boolean>()
                    val reading = launch { gate.updateRequired().collect { seen += it } }
                    runCurrent()
                    minimums.drop(1).forEach {
                        live = it
                        rechecks.ask()
                        runCurrent()
                    }
                    reading.cancel()
                    reads shouldBe minimums.size
                    // Nothing is stored at the first read, so it starts from "no update".
                    val answers = listOf(false) + minimums.map { updateRequired(INSTALLED, it) }
                    seen shouldBe answers.filterIndexed { i, answer -> i == 0 || answer != answers[i - 1] }
                }
            }
        }

        test("a read still running when asked again is replaced: only the new one answers") {
            runTest {
                val answers = mutableListOf(CompletableDeferred<Boolean>(), CompletableDeferred())
                var reads = 0
                val rechecks = UpdateRechecks()
                val gate = rechecks.rechecked(UpdateGate { flow { emit(answers[reads++].await()) } })
                val seen = mutableListOf<Boolean>()
                val reading = launch { gate.updateRequired().collect { seen += it } }
                runCurrent()
                rechecks.ask()
                runCurrent()
                answers.forEach { it.complete(true) }
                runCurrent()
                reading.cancel()
                seen shouldBe listOf(true)
            }
        }

        // M2-45: the rechecked gate is the one the app waits on.
        test("the rechecked gate's first read is the gate's own") {
            runTest {
                val ended = CompletableDeferred<Unit>()
                val inner =
                    object : UpdateGate {
                        override fun updateRequired() = flow { emit(false) }

                        override suspend fun firstRead() = ended.await()
                    }
                val waiting = launch { UpdateRechecks().rechecked(inner).firstRead() }
                runCurrent()
                waiting.isCompleted shouldBe false
                ended.complete(Unit)
                runCurrent()
                waiting.isCompleted shouldBe true
            }
        }

        test("an ask while no gate is read is not kept") {
            runTest {
                var reads = 0
                val rechecks = UpdateRechecks()
                rechecks.ask()
                val gate = rechecks.rechecked(UpdateGate { flow { emit(reads++ > 0) } })
                val reading = launch { gate.updateRequired().collect {} }
                runCurrent()
                reading.cancel()
                reads shouldBe 1
            }
        }
    })
