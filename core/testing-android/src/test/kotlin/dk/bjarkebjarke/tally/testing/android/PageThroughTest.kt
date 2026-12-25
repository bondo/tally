package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// trace: M2-260.1.1

/**
 * M2-260.1.1: the list at the cap is paged through by jumps. The negative cases: a row the screen never shows, a row
 * out of order, and a screen that does not move all fail.
 */
class PageThroughTest {
    private val rows = (0 until ROWS).map { "row $it" }
    private val jumps = mutableListOf<Int>()
    private val seen = mutableSetOf<String>()

    /** A screen of [SCREEN] rows of [list] that, as a lazy list does, does not scroll past its end. */
    private fun page(
        list: List<String> = rows,
        screen: (Int) -> List<String> = { list.drop(minOf(it, list.size - SCREEN)).take(SCREEN) },
    ) = pageThrough(rows, { jumps += it }) { screen(jumps.last()).also { seen += it } }

    @Test
    fun everyRowIsShownAndEachJumpStartsOnTheLastRowOfTheScreenBefore() {
        page()
        assertEquals(rows.toSet(), seen)
        assertEquals(listOf(0, 3, 6, 9), jumps)
    }

    @Test
    fun aListThatFitsTheScreenNeedsOneJump() {
        pageThrough(rows.take(SCREEN), { jumps += it }) { rows.take(SCREEN) }
        assertEquals(listOf(0), jumps)
    }

    @Test
    fun aRowTheListNeverShowsFails() {
        assertThrows(IllegalStateException::class.java) { page(rows - "row 5") }
    }

    @Test
    fun aRowOutOfOrderFails() {
        val swapped = rows.toMutableList().also { it[6] = "row 7" }.also { it[7] = "row 6" }
        assertThrows(IllegalStateException::class.java) { page(swapped) }
    }

    @Test
    fun aScreenThatDoesNotMoveFails() {
        assertThrows(IllegalStateException::class.java) { page(screen = { rows.take(SCREEN) }) }
    }

    @Test
    fun aScreenThatSkipsAheadFails() {
        assertThrows(IllegalStateException::class.java) { page(screen = { rows.drop(it + 1).take(SCREEN) }) }
    }

    @Test
    fun anEmptyScreenFails() {
        assertThrows(IllegalStateException::class.java) { page(screen = { emptyList() }) }
    }

    private companion object {
        const val ROWS = 11
        const val SCREEN = 4
    }
}
