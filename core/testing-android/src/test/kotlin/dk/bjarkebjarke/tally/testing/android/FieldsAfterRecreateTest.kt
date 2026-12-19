package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-105

/**
 * #1101: right after a rotation the screen can show no text field at all while the dialog is rebuilt, so one read
 * gave `[]`. The fields are read again until the screen shows some, on a clock the test controls.
 */
class FieldsAfterRecreateTest {
    private var now = 0L
    private var reads = 0
    private val clock =
        object : PollClock {
            override fun now() = now

            override fun pause() {
                now += POLL_MS
            }
        }

    @Test
    fun fieldsThatAppearLaterAreReturned() {
        val result = fieldsAfterRecreate(1_000, clock) { if (++reads < 3) emptyList() else listOf("Survival list") }
        assertEquals(listOf("Survival list"), result)
        assertEquals(3, reads)
    }

    @Test
    fun fieldsShownAtOnceAreReturnedWithoutWaiting() {
        assertEquals(listOf("a", ""), fieldsAfterRecreate(1_000, clock) { listOf("a", "") })
        assertEquals(0L, now)
    }

    @Test
    fun aScreenThatNeverShowsFieldsGivesEmptyAfterTheTimeout() {
        assertEquals(emptyList<String>(), fieldsAfterRecreate(1_000, clock) { emptyList() })
        assertEquals(1_000L, now)
    }

    @Test
    fun aFieldWithEmptyTextIsNotMissing() {
        assertEquals(listOf(""), fieldsAfterRecreate(1_000, clock) { listOf("") })
        assertEquals(0L, now)
    }

    private companion object {
        const val POLL_MS = 250L
    }
}
