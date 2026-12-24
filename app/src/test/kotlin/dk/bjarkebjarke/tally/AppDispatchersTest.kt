package dk.bjarkebjarke.tally

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.account.AccountModule
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.household.HouseholdModule
import dk.bjarkebjarke.tally.start.GateModule
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

/**
 * M1-202 (detekt InjectDispatcher): the modules run their work on the dispatchers they are given, not on ones they
 * name themselves. AppGraphTest checks that the app is given Default and IO.
 */
@RunWith(RobolectricTestRunner::class)
class AppDispatchersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Runs each block at once and counts it. */
    private class Counting : CoroutineDispatcher() {
        var dispatched = 0

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            dispatched++
            block.run()
        }
    }

    @Test
    fun theApplicationScopeRunsOnTheGivenDefault() {
        val default = Counting()
        val scope = ApplicationScopeModule.applicationScope(AppDispatchers(default = default))
        var ran = false
        scope.launch { ran = true }
        default.dispatched shouldBe 1
        ran shouldBe true
        scope.cancel()
    }

    @Test
    fun theHouseholdNameCopyRunsOnTheGivenIo() =
        runTest {
            val io = Counting()
            val store = HouseholdModule.householdNameStore(context, AppDispatchers(io = io))
            store.save(HouseholdNameCopy("home", "Home"))
            store.copy() shouldBe HouseholdNameCopy("home", "Home")
            io.dispatched shouldBe 2
        }

    @Test
    fun theCrashReportChoiceRunsOnTheGivenIo() =
        runTest {
            val io = Counting()
            val store = AccountModule.preferencesCrashReports(context, AppDispatchers(io = io))
            store.isSending() shouldBe false
            io.dispatched shouldBe 1
        }

    @Test
    fun theLastMinimumRunsOnTheGivenIo() =
        runTest {
            val io = Counting()
            val store = GateModule.minVersionStore(context, AppDispatchers(io = io))
            store.save(7L)
            val afterSave = io.dispatched
            afterSave shouldBeGreaterThan 0 // the DataStore also dispatches its own work, so the count is not exact
            store.last() shouldBe 7L
            io.dispatched shouldBeGreaterThan afterSave
        }
}
