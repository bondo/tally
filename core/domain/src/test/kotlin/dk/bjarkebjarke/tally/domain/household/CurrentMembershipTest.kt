package dk.bjarkebjarke.tally.domain.household

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/** M1-19.1: the user doc as the household screen reads it. */
class CurrentMembershipTest :
    FunSpec({
        test("a user is equal to another only by uid and household") {
            val joined = CurrentUser("sam", null).copy(householdId = "h1")
            joined shouldBe CurrentUser("sam", "h1")
            joined shouldNotBe CurrentUser("sam", "h2")
            joined shouldNotBe CurrentUser("anna", "h1")
        }
    })
