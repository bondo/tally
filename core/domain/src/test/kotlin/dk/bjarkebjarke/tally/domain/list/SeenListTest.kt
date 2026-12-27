package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

private val at = Instant.ofEpochSecond(5, 1_000)
private val later = Instant.ofEpochSecond(5, 2_000) // the smallest step of a server time

// trace: M2-330.1 LIST-04.3

/** M2-330.1: when a shared list on the server is still the one the user saw as they deleted it. */
class SeenListTest :
    FunSpec({
        test("the list is as it was seen with the same counts, and the same time if the phone knew one") {
            val times =
                mapOf(
                    (at to at) to true,
                    (at to later) to false, // changed since, also when the counts are the same again
                    (at to null) to false,
                    (null to at) to true, // a change of this phone was still queued
                    (null to later) to true,
                )
            val counts =
                mapOf(
                    (2 to 1) to true,
                    (3 to 1) to false, // someone added an item
                    (1 to 1) to false, // removed one
                    (2 to 2) to false, // ticked one
                    (2 to 0) to false, // unticked one
                    (3 to 2) to false,
                )
            for ((updated, sameTime) in times) {
                for ((counted, sameCounts) in counts) {
                    val now = SeenList(updated.second, counted.first, counted.second)
                    withClue("seen at ${updated.first} with 2 items, 1 ticked; now $now") {
                        SeenList(updated.first, itemCount = 2, haveCount = 1).isStill(now) shouldBe
                            (sameTime && sameCounts)
                    }
                }
            }
        }
    })
