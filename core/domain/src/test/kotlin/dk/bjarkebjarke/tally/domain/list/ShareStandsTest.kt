package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.Exhaustive
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import io.kotest.property.exhaustive.boolean
import java.time.Instant

// trace: M2-333 VIS-02.1
// trace: M2-335 VIS-02.1 VIS-04.1

/** M2-333, M2-335: when a share is still of the list that its creator shared, and when a list is as asked already. */
class ShareStandsTest :
    FunSpec({
        val time = Instant.ofEpochSecond(5, 1_000)
        val read = TallyList("l1", ListKind.PLAIN, "Films", "ann", null, Instant.EPOCH, time, 1, 0)

        test("a share stands while the list is private, not being deleted, and answered in time or as it was shown") {
            // the smallest step of a server time
            for (updated in listOf(time, time.plusNanos(1_000), time.minusNanos(1_000))) {
                for (sharedWith in listOf(null, "home", "")) {
                    for (deleting in listOf(false, true)) {
                        val now = read.copy(updatedAt = updated, sharedWith = sharedWith, deleting = deleting)
                        val private = sharedWith == null && !deleting
                        withClue("$now") {
                            shareStands(time, now, inTime = true) shouldBe private
                            shareStands(null, now, inTime = true) shouldBe private
                            shareStands(time, now, inTime = false) shouldBe (private && updated == time)
                            // what was shown is not known, as a change of this phone was unsent then
                            shareStands(null, now, inTime = false) shouldBe false
                        }
                    }
                }
            }
        }

        test("a share of a list that is gone, or that a newer app has changed, does not stand") {
            val newer = read.copy(schemaVersion = ListSchema.KNOWN_VERSION + 1L)
            for (inTime in listOf(true, false)) {
                shareStands(time, null, inTime) shouldBe false
                shareStands(null, null, inTime) shouldBe false
                shareStands(time, newer, inTime) shouldBe false
            }
        }

        test("a list is as asked once it is shared with the household its creator is in, or private") {
            isAsAsked(read.copy(sharedWith = "home"), "ann", share = true, "home") shouldBe true
            isAsAsked(read, "ann", share = false, "home") shouldBe true
            isAsAsked(read, "ann", share = false, null) shouldBe true
        }

        test("it is not while it is shared with another household, someone else's, being deleted, or gone") {
            val shared = read.copy(sharedWith = "home")
            isAsAsked(shared, "ann", share = true, "cabin") shouldBe false
            isAsAsked(shared, "ann", share = true, null) shouldBe false
            isAsAsked(read, "ann", share = true, null) shouldBe false // private, and its creator is in no household
            isAsAsked(read, "ann", share = true, "home") shouldBe false
            isAsAsked(shared, "ann", share = false, "home") shouldBe false
            for ((list, share) in listOf(shared to true, read to false)) {
                isAsAsked(list, "bob", share, "home") shouldBe false
                isAsAsked(list.copy(deleting = true), "ann", share, "home") shouldBe false
                isAsAsked(null, "ann", share, "home") shouldBe false
            }
        }

        test("no list is as asked both ways, and none that is as asked still lets a share be sent") {
            val households = Arb.element("home", "cabin").orNull()
            checkAll(households, households, Exhaustive.boolean()) { sharedWith, household, deleting ->
                val list = read.copy(sharedWith = sharedWith, deleting = deleting)
                val shared = isAsAsked(list, "ann", share = true, household)
                (shared && isAsAsked(list, "ann", share = false, household)) shouldBe false
                (shared && shareStands(time, list, inTime = true)) shouldBe false
            }
        }
    })
