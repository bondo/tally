package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.Held
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-213.2

/** M2-213: how a long list is read in parts; the reads themselves are in `LostAfterRestartEmulatorTest`. */
class FirestoreServerCopyTest {
    private val held = Held(false, Instant.EPOCH)
    private val reads = mutableListOf<List<String>>()

    /** [items] ids read in parts of two, the second answered with [second], if any, else with all it asks for. */
    private suspend fun read(
        items: Int,
        second: () -> Map<String?, Held>?,
    ) = inParts(List(items) { "i$it" }.toSet(), 2) { part ->
        reads += part
        if (reads.size == 2) second() else held(part)
    }

    private fun held(part: List<String>) = (part + null).associateWith { held }

    @Test
    fun `each item is asked for once, and all parts are one answer`() =
        runTest {
            listOf(0 to 1, 1 to 1, 2 to 1, 3 to 2, 5 to 3).forEach { (items, parts) ->
                reads.clear()
                read(items) { held(reads.last()) } shouldBe held(List(items) { "i$it" })
                reads.flatten() to reads.size shouldBe (List(items) { "i$it" } to parts) // for none, the list alone
            }
        }

    @Test
    fun `a part not answered leaves all unanswered, and one that finds the list gone ends the reading`() =
        listOf(null, emptyMap<String?, Held>()).forEach { second ->
            runTest {
                reads.clear()
                read(5) { second } shouldBe second
                reads.size shouldBe 2
            }
        }
}
