package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// trace: M2-102.1
class ReadFreshTest {
    private class Stale : RuntimeException("stale")

    private val isStale = { e: Throwable -> e is Stale }

    @Test
    fun aReadThatGoesStaleIsDoneAgain() {
        var calls = 0
        val result =
            readFresh(isStale) {
                calls++
                if (calls < 3) throw Stale()
                "labels"
            }
        assertEquals("labels", result)
        assertEquals(3, calls)
    }

    @Test
    fun aReadThatStaysStaleThrowsTheStaleErrorAfterThreeReads() {
        var calls = 0
        assertThrows(Stale::class.java) {
            readFresh(isStale) {
                calls++
                throw Stale()
            }
        }
        assertEquals(3, calls)
    }

    @Test
    fun anotherErrorIsThrownAtOnce() {
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            readFresh(isStale) {
                calls++
                error("boom")
            }
        }
        assertEquals(1, calls)
    }

    @Test
    fun aReadThatWorksRunsOnce() {
        var calls = 0
        readFresh(isStale) { calls++ }
        assertEquals(1, calls)
    }
}
