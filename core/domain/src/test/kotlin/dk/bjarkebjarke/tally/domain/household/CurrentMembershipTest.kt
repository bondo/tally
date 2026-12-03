package dk.bjarkebjarke.tally.domain.household

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/** M1-19: the user doc as the household screen reads it. */
class CurrentMembershipTest :
    FunSpec({
        test("a user without a household is not in one") {
            CurrentUser("sam", null).householdId shouldBe null
        }

        test("a create or a join moves the user into the household, and only that user") {
            val joined = CurrentUser("sam", null).copy(householdId = "h1")
            joined shouldBe CurrentUser("sam", "h1")
            joined shouldNotBe CurrentUser("sam", "h2")
            joined shouldNotBe CurrentUser("anna", "h1")
        }
    })
