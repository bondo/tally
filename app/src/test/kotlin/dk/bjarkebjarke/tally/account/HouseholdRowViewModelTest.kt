package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// trace: M2-181

/** A member of a household, for the hosts' tests: [FakeHouseholdDetails] names it "Vestergade 12". */
internal fun householdMember() = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }

/** The name under Account's Household row (wireframe 18): that of the signed-in user's live household, else none. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdRowViewModelTest {
    private val me = FakeCurrentMembership()
    private val details = FakeHouseholdDetails()

    @BeforeEach
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.shownName(): HouseholdRowViewModel {
        val model = HouseholdRowViewModel(me, details)
        model.name.launchIn(backgroundScope)
        testScheduler.runCurrent()
        return model
    }

    private fun TestScope.of(model: HouseholdRowViewModel): String? {
        testScheduler.runCurrent()
        return model.name.value
    }

    @Test
    fun `a member sees the household's name, also after a rename`() =
        runTest(UnconfinedTestDispatcher()) {
            me.user = CurrentUser("sam", "h1")
            val model = shownName()
            of(model) shouldBe "Vestergade 12"
            details.household.value = HouseholdState.Live("Nygade 3", "sam")
            of(model) shouldBe "Nygade 3"
        }

    @Test
    fun `no household has no name and reads no household`() =
        runTest(UnconfinedTestDispatcher()) {
            of(shownName()) shouldBe null
            details.listens shouldBe 0
        }

    @Test
    fun `a gone household has no name`() =
        runTest(UnconfinedTestDispatcher()) {
            me.user = CurrentUser("sam", "h1")
            val model = shownName()
            details.household.value = HouseholdState.Gone
            of(model) shouldBe null
        }

    @Test
    fun `signing out and leaving drop the name`() =
        runTest(UnconfinedTestDispatcher()) {
            me.user = CurrentUser("sam", "h1")
            val model = shownName()
            me.user = null
            of(model) shouldBe null
            me.user = CurrentUser("alex", "h2")
            of(model) shouldBe "Vestergade 12"
            me.user = CurrentUser("alex", null)
            of(model) shouldBe null
        }

    @Test
    fun `nothing is read before the row is shown`() {
        me.user = CurrentUser("sam", "h1")
        HouseholdRowViewModel(me, details)
        details.listens shouldBe 0
    }
}
