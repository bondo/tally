package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private class Reads(
    vararg val states: HouseholdState,
) : HouseholdDetails {
    val revoked = mutableListOf<String>()

    override fun household(householdId: String) = flowOf(*states)

    override fun members(householdId: String) = flowOf(listOf(HouseholdMember("me", "Me")))

    override suspend fun openInvites(householdId: String) = listOf(OpenInvite("code", "me", 1L))

    override suspend fun revokeInvite(code: String): Boolean {
        revoked += code
        return true
    }
}

private class Asked : HouseholdNotices {
    val rechecks = mutableListOf<Boolean>()

    override fun pending(): Flow<HouseholdNotice?> = emptyFlow()

    override suspend fun acknowledge() = Unit

    override suspend fun recheck(householdRefused: Boolean) {
        rechecks += householdRefused
    }
}

// trace: M2-117 HH-06.7 HH-06.8

/** M2-117 (review D-01): a refused household read asks the self-heal to check again. */
@OptIn(ExperimentalCoroutinesApi::class)
class RefusalCheckedDetailsTest :
    FunSpec({
        test("a household read that is refused or finds a tombstone asks for the check; the states pass through") {
            runTest {
                val asked = Asked()
                val live = HouseholdState.Live("Home", "owner")
                val details = RefusalCheckedDetails(Reads(live, HouseholdState.Gone), asked, backgroundScope)
                details.household("h").toList() shouldBe listOf(live, HouseholdState.Gone)
                runCurrent()
                asked.rechecks shouldBe listOf(true)
            }
        }

        test("a live or failed read asks for nothing, and the other calls go to the reads as they are") {
            runTest {
                val asked = Asked()
                val reads = Reads(HouseholdState.Live("Home", "owner"), HouseholdState.Failed)
                val details = RefusalCheckedDetails(reads, asked, backgroundScope)
                details.household("h").toList() shouldBe reads.states.toList()
                details.members("h").toList() shouldBe reads.members("h").toList()
                details.openInvites("h") shouldBe reads.openInvites("h")
                details.revokeInvite("code") shouldBe true
                runCurrent()
                reads.revoked shouldBe listOf("code")
                asked.rechecks shouldBe emptyList()
            }
        }
    })
