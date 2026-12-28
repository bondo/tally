package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

// trace: M2-333 VIS-02.1

/** M2-333: when a share on its way is still of the list that its creator shared. */
class ShareStandsTest :
    FunSpec({
        val time = Instant.ofEpochSecond(5, 1_000)
        val read = TallyList("l1", ListKind.PLAIN, "Films", "ann", null, Instant.EPOCH, time, 1, 0)

        test("a share stands while the list is private, not being deleted, and as it was read") {
            // the smallest step of a server time
            for (updated in listOf(time, time.plusNanos(1_000), time.minusNanos(1_000))) {
                for (sharedWith in listOf(null, "home", "")) {
                    for (deleting in listOf(false, true)) {
                        val now = read.copy(updatedAt = updated, sharedWith = sharedWith, deleting = deleting)
                        val private = sharedWith == null && !deleting
                        withClue("$now") {
                            shareStands(time, now) shouldBe (private && updated == time)
                            shareStands(null, now) shouldBe private // a change of this phone was unsent as it was read
                        }
                    }
                }
            }
        }

        test("a share of a list that is gone does not stand") {
            shareStands(time, null) shouldBe false
            shareStands(null, null) shouldBe false
        }
    })
