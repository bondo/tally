package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

// trace: M2-372 SYNC-01.5
// trace: M2-396
// trace: M2-372.4

/** M2-372: with less than 1 MiB free on the phone no change is handed to Firestore, which would end the app. */
class FreeSpaceTest :
    FunSpec({
        val mib = 1024L * 1024L

        test("boundary values: 1 MiB is enough and so is one byte more, one byte less is not, nor is a full phone") {
            FreeSpace.enough(mib + 1) shouldBe true
            FreeSpace.enough(mib) shouldBe true
            FreeSpace.enough(mib - 1) shouldBe false
            FreeSpace.enough(0) shouldBe false
        }

        test("the most that ten quick changes took in the trial (#1764) fits eight times over") {
            FreeSpace.enough(8 * 116 * 1024L) shouldBe false
        }

        test("property: more free space never refuses what less allowed") {
            checkAll(Arb.long(0, 4 * mib), Arb.long(0, 4 * mib)) { free, more ->
                (!FreeSpace.enough(free) || FreeSpace.enough(free + more)) shouldBe true
            }
        }
    })
