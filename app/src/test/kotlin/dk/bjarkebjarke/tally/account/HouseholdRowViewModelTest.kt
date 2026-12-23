package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// trace: M2-181.1

/** A member of a household, for the hosts' tests: [FakeHouseholdDetails] names it "Vestergade 12". */
internal fun householdMember() = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }

/** What stands under Account's Household row (wireframe 18, owner decision 7972141982 item 4). */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdRowViewModelTest {
    private val me = FakeCurrentMembership()
    private val details = FakeHouseholdDetails()
    private lateinit var shown: Job

    private val main = UnconfinedTestDispatcher()

    @BeforeEach
    fun setMain() = Dispatchers.setMain(main)

    @AfterEach
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.shownRow(): HouseholdRowViewModel {
        val model = HouseholdRowViewModel(me, details)
        shown = model.row.launchIn(backgroundScope)
        testScheduler.runCurrent()
        return model
    }

    private fun TestScope.of(model: HouseholdRowViewModel): HouseholdRow {
        testScheduler.runCurrent()
        return model.row.value
    }

    @Test
    fun `a member sees the household's name, also after a rename`() =
        runTest(main) {
            me.user = CurrentUser("sam", "h1")
            val model = shownRow()
            of(model) shouldBe HouseholdRow.Named("Vestergade 12")
            details.household.value = HouseholdState.Live("Nygade 3", "sam")
            of(model) shouldBe HouseholdRow.Named("Nygade 3")
        }

    @Test
    fun `no household is none and reads no household`() =
        runTest(main) {
            of(shownRow()) shouldBe HouseholdRow.None
            details.listens shouldBe 0
        }

    /** A create or join names the household before its commit, so the read is refused (#724): that is not "None". */
    @Test
    fun `a gone household is not called none`() =
        runTest(main) {
            me.user = CurrentUser("sam", "h1")
            val model = shownRow()
            details.household.value = HouseholdState.Gone
            of(model) shouldBe HouseholdRow.Unread
        }

    @Test
    fun `another household's name is dropped while the new one is read`() =
        runTest(main) {
            me.user = CurrentUser("sam", "h1")
            val model = shownRow()
            details.scripted += MutableSharedFlow<HouseholdState>()
            me.user = CurrentUser("sam", "h2")
            of(model) shouldBe HouseholdRow.Unread
        }

    @Test
    fun `a failed read is not called none`() =
        runTest(main) {
            me.user = CurrentUser("sam", "h1")
            val model = shownRow()
            details.household.value = HouseholdState.Failed
            of(model) shouldBe HouseholdRow.Unread
        }

    @Test
    fun `signing out, another account and leaving drop the name`() =
        runTest(main) {
            me.user = CurrentUser("sam", "h1")
            val model = shownRow()
            me.user = null
            of(model) shouldBe HouseholdRow.Unread
            me.user = CurrentUser("alex", "h2")
            of(model) shouldBe HouseholdRow.Named("Vestergade 12")
            me.user = CurrentUser("alex", null)
            of(model) shouldBe HouseholdRow.None
        }

    /** A rotation or the export's file picker stops the screen briefly: the name stays. After that it is dropped. */
    @Test
    fun `the name is kept through a short stop and not after it`() =
        runTest(main) {
            me.user = CurrentUser("sam", "h1")
            val model = shownRow()
            shown.cancel()
            testScheduler.advanceTimeBy(4_999)
            of(model) shouldBe HouseholdRow.Named("Vestergade 12")
            testScheduler.advanceTimeBy(2)
            of(model) shouldBe HouseholdRow.Unread
        }

    @Test
    fun `nothing is read before the row is shown`() {
        me.user = CurrentUser("sam", "h1")
        HouseholdRowViewModel(me, details)
        details.listens shouldBe 0
    }
}
