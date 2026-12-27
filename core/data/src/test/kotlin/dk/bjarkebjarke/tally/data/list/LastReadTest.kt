package dk.bjarkebjarke.tally.data.list

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.jupiter.api.Test

// trace: M2-344 ITEM-04.1

private class Source(
    val value: String,
)

class LastReadTest {
    private var reads = 0
    private val last =
        LastRead<Source, List<String>> {
            reads++
            listOf(it.value)
        }

    @Test
    fun theSameSourceIsReadOnce() {
        val source = Source("a")
        val first = last.of(source)
        last.of(source) shouldBeSameInstanceAs first
        reads shouldBe 1
    }

    @Test
    fun anotherSourceIsRead() {
        val source = Source("a")
        last.of(source)
        last.of(Source("b")) shouldBe listOf("b")
        last.of(source) shouldBe listOf("a")
        reads shouldBe 3
    }
}
