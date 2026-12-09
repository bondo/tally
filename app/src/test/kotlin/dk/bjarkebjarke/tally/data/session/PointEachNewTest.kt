package dk.bjarkebjarke.tally.data.session

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.jupiter.api.Test

/**
 * M2-42 (R1-01 of PR 757): FirestoreSession.clear drops its instance and getInstance then answers a new one, which
 * must reach the emulator too. Until then getInstance answers the same one, already in use: Firestore refuses to
 * point it twice.
 */
class PointEachNewTest {
    @Test
    fun pointsEachNewInstanceOnceBeforeAnsweringIt() {
        val first = Any()
        val second = Any()
        var current = first
        val pointed = mutableListOf<Any>()
        val instances = PointEachNew({ current }) { pointed += it }
        instances() shouldBeSameInstanceAs first
        instances() shouldBeSameInstanceAs first
        pointed shouldBe listOf(first)
        current = second
        instances() shouldBeSameInstanceAs second
        pointed shouldBe listOf(first, second)
    }

    @Test
    fun answersNothingItHasNotPointed() {
        val instances = PointEachNew({ Any() }) { error("unreachable emulator") }
        runCatching { instances() }.isFailure shouldBe true
    }
}
