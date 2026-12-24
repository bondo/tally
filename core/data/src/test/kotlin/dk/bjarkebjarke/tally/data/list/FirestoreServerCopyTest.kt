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

    /** What [ids], in parts of two, are read as when part [at] is answered with [odd], the others with all they ask. */
    private suspend fun read(
        ids: Set<String>,
        at: Int = 0,
        odd: Map<String?, Held>? = null,
    ) = inParts(ids, 2) { part ->
        reads += part
        if (reads.size == at) odd else part.associateWith<String?, Held> { held } + (null to held)
    }

    @Test
    fun `each item is asked for once, and all parts are one answer`() =
        runTest {
            listOf(0 to 1, 1 to 1, 2 to 1, 3 to 2, 5 to 3).forEach { (items, parts) ->
                reads.clear()
                val ids = List(items) { "i$it" }.toSet()
                read(ids) shouldBe (ids + null).associateWith { held }
                reads.size shouldBe parts // the list alone is read too
                reads.flatten() shouldBe ids.toList()
            }
        }

    @Test
    fun `a part not answered leaves the whole list unanswered, one that found the list gone says so`() =
        runTest {
            read(setOf("a", "b", "c", "d", "e"), at = 2, odd = null) shouldBe null
            reads.clear()
            read(setOf("a", "b", "c", "d", "e"), at = 2, odd = emptyMap()) shouldBe emptyMap()
            reads.size shouldBe 2 // the rest is not read
        }
}
