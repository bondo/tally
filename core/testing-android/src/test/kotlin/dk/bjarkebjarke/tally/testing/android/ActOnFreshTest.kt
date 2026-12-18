package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * #1052: a UiObject2 held across a window change (the app switch through Recents) goes stale. The helper finds the
 * object again after each stale act instead of waiting longer on the dead one.
 */
class ActOnFreshTest {
    private class Stale : RuntimeException("stale")

    /**
     * A fake node that goes stale on its first [staleActs] acts, as an object does when the window under it
     * changes.
     */
    private class Node(
        private var staleActs: Int,
    ) {
        var acted = 0

        fun act(): String {
            if (staleActs > 0) {
                staleActs--
                throw Stale()
            }
            acted++
            return "ok"
        }
    }

    private val isStale = { e: Throwable -> e is Stale }

    @Test
    fun anObjectThatGoesStaleIsFoundAgainAndActedOn() {
        val found = mutableListOf<Node>()
        val result =
            actOnFresh(
                find = { Node(staleActs = if (found.isEmpty()) 1 else 0).also { found += it } },
                act = { it.act() },
                isStale = isStale,
            )
        assertEquals("ok", result)
        assertEquals(2, found.size)
        assertEquals(0, found[0].acted)
        assertEquals(1, found[1].acted)
    }

    @Test
    fun aFreshObjectIsActedOnOnceWithoutAFurtherFind() {
        var finds = 0
        actOnFresh(find = {
            finds++
            Node(0)
        }, act = { it.act() }, isStale = isStale)
        assertEquals(1, finds)
    }

    @Test
    fun nothingFoundGivesNull() {
        assertNull(actOnFresh<Node, String>(find = { null }, act = { it.act() }, isStale = isStale))
    }

    @Test
    fun anObjectThatIsAlwaysStaleFailsWithTheStaleErrorAfterAFewFinds() {
        var finds = 0
        val e =
            assertThrows(Stale::class.java) {
                actOnFresh(find = {
                    finds++
                    Node(Int.MAX_VALUE)
                }, act = { it.act() }, isStale = isStale)
            }
        assertEquals("stale", e.message)
        assertEquals(MAX_FINDS, finds)
    }

    @Test
    fun aFindThatFindsNothingAfterAStaleActRethrowsTheStaleError() {
        var finds = 0
        assertThrows(Stale::class.java) {
            actOnFresh(
                find = {
                    finds++
                    if (finds == 1) Node(Int.MAX_VALUE) else null
                },
                act = { it.act() },
                isStale = isStale,
            )
        }
        assertEquals(2, finds)
    }

    @Test
    fun anErrorThatIsNotStaleIsNotRetried() {
        var finds = 0
        val boom = IllegalStateException("boom")
        val e =
            assertThrows(IllegalStateException::class.java) {
                actOnFresh<Node, String>(find = {
                    finds++
                    Node(0)
                }, act = { throw boom }, isStale = isStale)
            }
        assertSame(boom, e)
        assertEquals(1, finds)
    }

    private companion object {
        const val MAX_FINDS = 3
    }
}
