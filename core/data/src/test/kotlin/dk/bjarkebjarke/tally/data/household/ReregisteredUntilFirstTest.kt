package dk.bjarkebjarke.tally.data.household

import dk.bjarkebjarke.tally.data.session.NOT_LISTENING
import dk.bjarkebjarke.tally.data.session.notListening
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

// trace: M2-107.1
// trace: M2-166
@OptIn(ExperimentalCoroutinesApi::class)
class ReregisteredUntilFirstTest {
    @Test
    fun `a listener that never answers is registered again until one does`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    // The first registration is on an instance a sign-out terminates: it never answers (#1141).
                    if (registrations.incrementAndGet() == 1) awaitCancellation()
                    emit("doc")
                }
            reregisteredUntilFirst(20) { source }.toList() shouldBe listOf("doc")
            registrations.get() shouldBe 2
        }

    @Test
    fun `a listener slower than the wait still answers, and the others are removed`() =
        runTest {
            val registrations = AtomicInteger()
            val removed = AtomicInteger()
            val source =
                flow {
                    registrations.incrementAndGet()
                    try {
                        delay(50) // the server's answer takes two and a half waits
                        emit("doc")
                        awaitCancellation()
                    } finally {
                        removed.incrementAndGet()
                    }
                }
            val seen = mutableListOf<String>()
            val job = launch { reregisteredUntilFirst(20) { source }.collect { seen += it } }
            advanceTimeBy(1_000)
            seen shouldBe listOf("doc")
            registrations.get() shouldBe 3 // at 0, 20 and 40 ms; the first answers at 50 ms
            removed.get() shouldBe 2
            job.cancel()
        }

    @Test
    fun `an answer just before, at and just after the end of the wait arrives`() =
        runTest {
            for (answerMs in listOf(19L, 20L, 21L)) {
                val source =
                    flow {
                        delay(answerMs)
                        emit("doc")
                        awaitCancellation()
                    }
                val seen = mutableListOf<String>()
                val job = launch { reregisteredUntilFirst(20) { source }.collect { seen += it } }
                advanceTimeBy(1_000)
                seen shouldBe listOf("doc")
                job.cancel()
            }
        }

    @Test
    fun `an error from a superseded listener does not end the flow`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    if (registrations.incrementAndGet() == 1) {
                        delay(25)
                        error("superseded")
                    }
                    delay(10)
                    emit("doc")
                }
            reregisteredUntilFirst(20) { source }.toList() shouldBe listOf("doc")
        }

    @Test
    fun `an error from another listener at the time of the answer does not end the flow`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    if (registrations.incrementAndGet() == 1) {
                        delay(30)
                        emit("doc")
                    } else {
                        delay(10)
                        error("loser")
                    }
                }
            reregisteredUntilFirst(20) { source }.toList() shouldBe listOf("doc")
        }

    @Test
    fun `cancelling the collector removes every silent listener`() =
        runTest {
            val listening = AtomicInteger()
            val source =
                flow<String> {
                    listening.incrementAndGet()
                    try {
                        awaitCancellation()
                    } finally {
                        listening.decrementAndGet()
                    }
                }
            val job = launch { reregisteredUntilFirst(20) { source }.collect {} }
            advanceTimeBy(70)
            listening.get() shouldBe 4 // registered at 0, 20, 40 and 60 ms
            job.cancel()
            runCurrent()
            listening.get() shouldBe 0
        }

    @Test
    fun `an answer inside the wait is not registered again`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    registrations.incrementAndGet()
                    emit("doc")
                }
            reregisteredUntilFirst(10_000) { source }.toList() shouldBe listOf("doc")
            registrations.get() shouldBe 1
        }

    @Test
    fun `a silence after the first answer is not registered again`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    registrations.incrementAndGet()
                    emit("doc")
                    awaitCancellation()
                }
            val seen = mutableListOf<String>()
            val job = launch { reregisteredUntilFirst(20) { source }.collect { seen += it } }
            advanceTimeBy(200)
            job.cancel()
            seen shouldBe listOf("doc")
            registrations.get() shouldBe 1
        }

    @Test
    fun `a listener that ends with an error passes the error on`() =
        runTest {
            val source = flow<String> { error("terminated") }
            val failure = runCatching { reregisteredUntilFirst(20) { source }.toList() }.exceptionOrNull()
            failure?.message shouldBe "terminated"
        }

    @Test
    fun `a registration refused before any answer is registered again`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    // 1: silent (instance being terminated); 2: refused (clear still running); 3: the new instance.
                    when (registrations.incrementAndGet()) {
                        1 -> awaitCancellation()
                        2 -> error("refused")
                        else -> emit("doc")
                    }
                }
            reregisteredUntilFirst(20, retryOn = { it.message == "refused" }) { source }.toList() shouldBe listOf("doc")
            registrations.get() shouldBe 3
        }

    @Test
    fun `an error the caller does not retry still ends the flow`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow<String> {
                    registrations.incrementAndGet()
                    error("rules")
                }
            val failure =
                runCatching { reregisteredUntilFirst(20, retryOn = { it.message == "refused" }) { source }.toList() }
                    .exceptionOrNull()
            failure?.message shouldBe "rules"
            registrations.get() shouldBe 1
        }

    @Test
    fun `a refusal after the first answer is not retried`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    registrations.incrementAndGet()
                    emit("doc")
                    error("refused")
                }
            val failure =
                runCatching { reregisteredUntilFirst(20, retryOn = { true }) { source }.toList() }.exceptionOrNull()
            failure?.message shouldBe "refused"
            registrations.get() shouldBe 1
        }

    @Test
    fun `an empty source ends the flow and removes the silent listeners`() =
        runTest {
            val registrations = AtomicInteger()
            val removed = AtomicInteger()
            val source =
                flow<String> {
                    if (registrations.incrementAndGet() == 1) {
                        try {
                            awaitCancellation()
                        } finally {
                            removed.incrementAndGet()
                        }
                    }
                }
            reregisteredUntilFirst(20) { source }.toList() shouldBe emptyList()
            removed.get() shouldBe 1
        }

    @Test
    fun `an earlier listener that answers while a refusal waits ends the registering`() =
        runTest {
            val registrations = AtomicInteger()
            val source =
                flow {
                    if (registrations.incrementAndGet() > 1) error("refused")
                    delay(30)
                    emit("doc")
                }
            reregisteredUntilFirst(20, retryOn = { it.message == "refused" }) { source }.toList() shouldBe listOf("doc")
            registrations.get() shouldBe 2
        }

    @Test
    fun `only the refusal document closes with is retried`() {
        // FirebaseFirestoreException.Code cannot load in a JVM test, so the message is what the predicate pins.
        notListening(IllegalStateException(NOT_LISTENING)) shouldBe true
        notListening(IllegalStateException("denied")) shouldBe false
        notListening(IllegalStateException()) shouldBe false
    }
}
