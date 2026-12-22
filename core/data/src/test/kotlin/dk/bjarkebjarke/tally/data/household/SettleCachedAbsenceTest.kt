package dk.bjarkebjarke.tally.data.household

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

// trace: M1-39.5
class SettleCachedAbsenceTest {
    private fun absent(s: String) = s == "cached-absent"

    @Test
    fun `a cached absence with no later snapshot is emitted after the wait`() =
        runBlocking<Unit> {
            flowOf("cached-absent").settleCachedAbsence(::absent, 20).toList() shouldBe listOf("cached-absent")
        }

    @Test
    fun `a snapshot that is not a cached absence passes at once`() =
        runBlocking<Unit> {
            flowOf("server-absent", "doc").settleCachedAbsence(::absent, 10_000).toList() shouldBe
                listOf("server-absent", "doc")
        }

    @Test
    fun `a server snapshot inside the wait replaces the cached absence`() =
        runBlocking {
            val source = MutableSharedFlow<String>()
            val seen = mutableListOf<String>()
            val job = launch { source.settleCachedAbsence(::absent, 10_000).collect { seen += it } }
            while (source.subscriptionCount.value == 0) kotlinx.coroutines.yield()
            source.emit("cached-absent")
            source.emit("doc")
            while (seen.isEmpty()) kotlinx.coroutines.yield()
            seen shouldBe listOf("doc")
            job.cancel()
        }
}
