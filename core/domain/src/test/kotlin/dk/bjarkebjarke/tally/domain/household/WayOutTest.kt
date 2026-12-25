package dk.bjarkebjarke.tally.domain.household

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

private const val HOME = "home"
private val joined = OwnMember(Instant.ofEpochSecond(5, 1_000))
private val again = OwnMember(Instant.ofEpochSecond(5, 2_000)) // the smallest step of a server time

// trace: M2-156.1.1

/** M2-156.1.1: when a late write of a Leave, a Delete household or a self-heal is still meant. */
class WayOutTest :
    FunSpec({
        test("a Leave's write stands only in no other household, the member doc gone or the one it began with") {
            val members =
                mapOf(
                    (joined to null) to true, // the Leave's own batch, or the other device's Leave
                    (joined to joined) to true,
                    (joined to again) to false, // left and joined again
                    (joined to OwnMember(null)) to false,
                    (OwnMember(null) to OwnMember(null)) to true, // an old doc without the field
                    (OwnMember(null) to again) to false,
                    (null to null) to true,
                    (null to again) to false, // no member as it began, one now
                    (null to OwnMember(null)) to false,
                )
            for ((current, inNoOther) in mapOf(null to true, HOME to true, "next" to false, "" to false)) {
                for ((docs, sameMember) in members) {
                    val (then, now) = docs
                    withClue("users doc $current, member doc $then, then $now") {
                        wayOutStands(HOME, current, then, now) shouldBe (inNoOther && sameMember)
                    }
                }
            }
        }

        test("without a member doc to read, as for Delete household, only the users doc decides") {
            wayOutStands(HOME, current = null) shouldBe true
            wayOutStands(HOME, current = HOME) shouldBe true
            wayOutStands(HOME, current = "next") shouldBe false
        }
    })
