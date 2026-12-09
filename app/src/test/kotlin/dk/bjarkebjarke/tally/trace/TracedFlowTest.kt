package dk.bjarkebjarke.tally.trace

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

private class RecordingTracer : SectionTracer {
    val events = mutableListOf<String>()

    /** The events without their cookies. */
    val names get() = events.map { it.substringBeforeLast(' ') }

    override fun begin(
        name: String,
        cookie: Int,
    ) {
        events += "begin $name $cookie"
    }

    override fun end(
        name: String,
        cookie: Int,
    ) {
        events += "end $name $cookie"
    }
}

/** M2-41: a gate's trace section runs from the subscription to the first value, and never stays open. */
@OptIn(ExperimentalCoroutinesApi::class)
class TracedFlowTest {
    private val tracer = RecordingTracer()

    @Test
    fun endsOnTheFirstValueAndOnlyOnce() =
        runTest(UnconfinedTestDispatcher()) {
            val source = MutableSharedFlow<Int>()
            val seen = mutableListOf<Int>()
            val job = launch { source.tracedUntilFirst("gate:name", tracer).collect { seen += it } }
            tracer.names shouldBe listOf("begin gate:name")
            source.emit(1)
            tracer.names shouldBe listOf("begin gate:name", "end gate:name")
            source.emit(2)
            seen shouldBe listOf(1, 2)
            tracer.names shouldBe listOf("begin gate:name", "end gate:name")
            job.cancelAndJoin()
            tracer.names shouldBe listOf("begin gate:name", "end gate:name")
        }

    @Test
    fun endsOnCancellationBeforeAnyValue() =
        runTest(UnconfinedTestDispatcher()) {
            val job = launch { MutableSharedFlow<Int>().tracedUntilFirst("gate:update", tracer).collect {} }
            tracer.names shouldBe listOf("begin gate:update")
            job.cancelAndJoin()
            tracer.names shouldBe listOf("begin gate:update", "end gate:update")
        }

    @Test
    fun endsWhenTheSourceFailsBeforeAnyValue() =
        runTest {
            shouldThrow<IllegalStateException> {
                flow<Int> { error("no") }.tracedUntilFirst("gate:selfHeal", tracer).collect {}
            }
            tracer.names shouldBe listOf("begin gate:selfHeal", "end gate:selfHeal")
        }

    @Test
    fun endsWhenTheSourceCompletesEmpty() =
        runTest {
            flowOf<Int>().tracedUntilFirst("gate:emailVerified", tracer).collect {}
            tracer.names shouldBe listOf("begin gate:emailVerified", "end gate:emailVerified")
        }

    @Test
    fun aFirstCollectorStillGetsTheValues() =
        runTest {
            flowOf(7, 8).tracedUntilFirst("gate:name", tracer).first() shouldBe 7
            tracer.names shouldBe listOf("begin gate:name", "end gate:name")
        }

    @Test
    fun sectionWrapsABlockAndEndsWhenItThrows() =
        runTest {
            tracer.section("selfHeal:markers") { 5 } shouldBe 5
            tracer.names shouldBe listOf("begin selfHeal:markers", "end selfHeal:markers")
            tracer.events.clear()
            shouldThrow<IllegalStateException> { tracer.section("selfHeal:markers") { error("x") } }
            tracer.names shouldBe listOf("begin selfHeal:markers", "end selfHeal:markers")
        }

    @Test
    fun sectionEndsWhenCancelled() =
        runTest(UnconfinedTestDispatcher()) {
            val never = CompletableDeferred<Unit>()
            val job = launch { tracer.section("selfHeal:markers") { never.await() } }
            tracer.names shouldBe listOf("begin selfHeal:markers")
            job.cancelAndJoin()
            tracer.names shouldBe listOf("begin selfHeal:markers", "end selfHeal:markers")
        }

    @Test
    fun beginAndEndOfOneSectionShareTheirCookie() =
        runTest {
            flowOf(1).tracedUntilFirst("gate:name", tracer).collect {}
            val (begin, end) = tracer.events.map { it.split(" ") }
            end[2] shouldBe begin[2]
        }

    @Test
    fun overlappingAndLaterSectionsGetDifferentCookies() =
        runTest(UnconfinedTestDispatcher()) {
            val first = MutableSharedFlow<Int>()
            val second = MutableSharedFlow<Int>()
            val a = launch { first.tracedUntilFirst("gate:name", tracer).collect {} }
            val b = launch { second.tracedUntilFirst("gate:name", tracer).collect {} }
            tracer.section("selfHeal:markers") {}
            a.cancelAndJoin()
            b.cancelAndJoin()
            val begins = tracer.events.filter { it.startsWith("begin") }.map { it.substringAfterLast(" ") }
            begins.size shouldBe 3
            begins.toSet().size shouldBe 3
        }
}
