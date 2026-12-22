package dk.bjarkebjarke.tally.data.household

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

// trace: M2-107.1 M2-166
@OptIn(ExperimentalCoroutinesApi::class)
class ReregisteredUntilFirstTest {
    @Test
    fun `a listener that never answers is registered again until one does`() {
        runBlocking {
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
    fun `an answer inside the wait is not registered again`() {
        runBlocking {
            val registrations = AtomicInteger()
            val source =
                flow {
                    registrations.incrementAndGet()
                    emit("doc")
                }
            reregisteredUntilFirst(10_000) { source }.toList() shouldBe listOf("doc")
            registrations.get() shouldBe 1
        }
    }

    @Test
    fun `a silence after the first answer is not registered again`() {
        runBlocking {
            val registrations = AtomicInteger()
            val source =
                flow {
                    registrations.incrementAndGet()
                    emit("doc")
                    awaitCancellation()
                }
            val seen = mutableListOf<String>()
            val job = launch { reregisteredUntilFirst(20) { source }.collect { seen += it } }
            delay(200)
            job.cancel()
            seen shouldBe listOf("doc")
            registrations.get() shouldBe 1
        }
    }

    @Test
    fun `a listener that ends with an error passes the error on`() {
        runBlocking {
            val source = flow<String> { error("terminated") }
            val failure = runCatching { reregisteredUntilFirst(20) { source }.toList() }.exceptionOrNull()
            failure?.message shouldBe "terminated"
        }
    }

    @Test
    fun `a registration refused before any answer is registered again`() {
        runBlocking {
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
    }

    @Test
    fun `an error the caller does not retry still ends the flow`() {
        runBlocking {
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
    }

    @Test
    fun `a refusal after the first answer is not retried`() {
        runBlocking {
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
    }

    @Test
    fun `only the refusal document closes with is retried`() {
        // FirebaseFirestoreException.Code cannot load in a JVM test, so the message is what the predicate pins.
        notListening(IllegalStateException(NOT_LISTENING)) shouldBe true
        notListening(IllegalStateException("denied")) shouldBe false
        notListening(IllegalStateException()) shouldBe false
    }
}
