package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test

// trace: M2-117 HH-06.7 HH-06.8

/** M2-117 (review D-01): a refused household read asks the self-heal to check again, others do not. */
@OptIn(ExperimentalCoroutinesApi::class)
class RefusalCheckedDetailsTest {
    private val reads = FakeHouseholdDetails()
    private val notices = FakeHouseholdNotices()
    private val details = RefusalCheckedDetails(reads, notices, CoroutineScope(UnconfinedTestDispatcher()))

    @Test
    fun onlyAGoneHouseholdAsksForTheCheckAndEveryStatePassesThrough() =
        runBlocking<Unit> {
            for (state in listOf(HouseholdState.Live("Home", "sam"), HouseholdState.Failed, HouseholdState.Gone)) {
                reads.household.value = state
                details.household("h1").first() shouldBe state
            }
            notices.rechecks shouldBe listOf(true)
            details.members("h1").first() // the home reads only the members
            reads.members.value = null
            details.members("h1").first() shouldBe null
            notices.rechecks shouldBe listOf(true, true)
        }
}
