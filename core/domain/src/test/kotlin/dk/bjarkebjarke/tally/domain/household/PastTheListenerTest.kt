package dk.bjarkebjarke.tally.domain.household

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private const val HOME = "home"
private val removal = HouseholdFacts.InHousehold(HOME, ownMemberDoc = false, household = HouseholdDoc.Refused)

// trace: M2-299

/** M2-299: what facts that look like a removal say, once `users/{uid}` has been read past any listener. */
class PastTheListenerTest :
    FunSpec({
        test("a removal stands only while users doc still has that household; none is none, another no answer") {
            val read =
                mapOf(
                    HOME to removal,
                    null to HouseholdFacts.NoHousehold,
                    "next" to null,
                    "" to null,
                )
            for ((current, facts) in read) {
                withClue("users doc $current") { pastTheListener(removal, current) shouldBe facts }
            }
        }

        test("facts that are no removal stay as they are, whatever the users doc says") {
            val others =
                listOf(
                    removal.copy(ownMemberDoc = true),
                    removal.copy(household = HouseholdDoc.Live("ann")),
                    removal.copy(household = HouseholdDoc.Tombstone("ann")),
                )
            for (facts in others) {
                for (current in listOf(HOME, null, "next")) {
                    withClue("$facts, users doc $current") { pastTheListener(facts, current) shouldBe facts }
                }
            }
        }

        test("only no own member doc and a refused household look like a removal") {
            removal.looksRemoved shouldBe true
            removal.copy(ownMemberDoc = true).looksRemoved shouldBe false
            removal.copy(household = HouseholdDoc.Live("ann")).looksRemoved shouldBe false
            removal.copy(household = HouseholdDoc.Tombstone("ann")).looksRemoved shouldBe false
        }
    })
