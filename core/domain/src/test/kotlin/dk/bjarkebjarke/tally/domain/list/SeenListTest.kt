package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

// trace: M2-330.1 LIST-04.3

/** M2-330.1: when a shared list on the server is still the one the user saw as they deleted it. */
class SeenListTest :
    FunSpec({
        test("the list is as it was seen with the same counts, and the same time if the phone knew one") {
            val time = Instant.ofEpochSecond(5, 1_000)
            val seen = SeenList(time, itemCount = 2, haveCount = 1)
            // the same; then someone added, removed, ticked or unticked an item, or added a ticked one
            for ((items, have) in listOf(2 to 1, 3 to 1, 1 to 1, 2 to 2, 2 to 0, 3 to 2)) {
                for (updated in listOf(time, time.plusNanos(1_000), null)) { // the smallest step of a server time
                    val now = SeenList(updated, items, have)
                    val sameCounts = items == 2 && have == 1
                    withClue("$now") {
                        seen.isStill(now) shouldBe (sameCounts && updated == time)
                        seen.copy(updatedAt = null).isStill(now) shouldBe sameCounts // a change here was queued
                    }
                }
            }
        }
    })
