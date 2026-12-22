package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeServerListIds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.set
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// trace: M2-175

private val listIds = Arb.set(Arb.string(1..4), 0..5)
private val answers =
    arbitrary { ListsAnswer(listIds.bind(), Arb.boolean().bind(), Arb.boolean().bind()) }.orNull(0.2)

private fun ListsAnswer?.confirmed() = this != null && !fromCache && !pendingWrites

/** M2-175 (L18, review C-10): times are pruned to the visible lists, only on an answer the server has confirmed. */
@OptIn(ExperimentalCoroutinesApi::class)
class LastOpenedPruneTest :
    FunSpec({
        test("the ids are known only when both queries are answered by the server, and are then those of both") {
            checkAll(answers, answers) { own, shared ->
                val expected = if (own.confirmed() && shared.confirmed()) own!!.ids + shared!!.ids else null
                serverListIds(own, shared) shouldBe expected
            }
        }

        test("each thing that makes an answer incomplete stops it, on either query alone") {
            val good = ListsAnswer(setOf("a"), fromCache = false, pendingWrites = false)
            listOf(null, good.copy(fromCache = true), good.copy(pendingWrites = true)).forEach { bad ->
                serverListIds(bad, good) shouldBe null
                serverListIds(good, bad) shouldBe null
            }
            serverListIds(good, good) shouldBe setOf("a")
        }

        test("only the times of lists the server does not show are dropped") {
            runTest {
                checkAll(listIds, listIds) { opened, visible ->
                    val store = FakeLastOpenedStore(opened.associateWith { 7L })
                    val lists = FakeServerListIds().apply { answer = visible }

                    LastOpenedPrune(lists, store).run()

                    store.times shouldBe opened.intersect(visible).associateWith { 7L }
                }
            }
        }

        test("without an answer every time stays; the first answer prunes, and a later one is not followed") {
            runTest {
                val store = FakeLastOpenedStore(mapOf("a" to 1L, "b" to 2L))
                val lists = FakeServerListIds()
                val run = launch { LastOpenedPrune(lists, store).run() }
                runCurrent()
                store.times shouldBe mapOf("a" to 1L, "b" to 2L)

                lists.answer = setOf("a")
                runCurrent()
                lists.answer = emptySet()
                runCurrent()

                run.isCompleted shouldBe true
                store.times shouldBe mapOf("a" to 1L)
            }
        }
    })
