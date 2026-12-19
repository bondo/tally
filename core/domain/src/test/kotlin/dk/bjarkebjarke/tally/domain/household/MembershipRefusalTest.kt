package dk.bjarkebjarke.tally.domain.household

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M1-39.5
class MembershipRefusalTest :
    FunSpec({
        test("a set household refuses as already in one, whatever the name") {
            membershipRefusal("h1", "Ann") shouldBe Membership.AlreadyInHousehold
            membershipRefusal("h1", null) shouldBe Membership.AlreadyInHousehold
        }
        test("no household and no name fails") {
            membershipRefusal(null, null) shouldBe Membership.Failed
        }
        test("no household and a name is not refused") {
            membershipRefusal(null, "Ann") shouldBe null
        }
    })
