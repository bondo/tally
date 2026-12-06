package dk.bjarkebjarke.tally.household

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

/**
 * M1-101 and M1-102: the household-name copy (PLAN 3.1 HH-06 household name) survives a restart, one household at a
 * time, until it is deleted.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PreferencesHouseholdNameStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun TestScope.store(
        io: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler),
        on: Context = context,
    ) = PreferencesHouseholdNameStore(on, io)

    @Test
    fun noCopyAtFirst() =
        runTest {
            store().copy() shouldBe null
        }

    @Test
    fun aSavedCopyIsReadBackByANewStore() =
        runTest {
            store().save(HouseholdNameCopy("home", "Home"))
            store().copy() shouldBe HouseholdNameCopy("home", "Home")
        }

    @Test
    fun aCopyOfAnotherHouseholdReplacesTheOldOne() =
        runTest {
            val store = store()
            store.save(HouseholdNameCopy("home", "Home"))
            store.save(HouseholdNameCopy("away", "Away"))
            store.copy() shouldBe HouseholdNameCopy("away", "Away")
            store.save(HouseholdNameCopy("away", "Cabin"))
            store().copy() shouldBe HouseholdNameCopy("away", "Cabin")
        }

    @Test
    fun aDeletedCopyIsGoneAlsoForANewStore() =
        runTest {
            store().delete() shouldBe true // with no copy, too
            store().save(HouseholdNameCopy("home", "Home"))
            store().delete() shouldBe true
            store().copy() shouldBe null
            context.getSharedPreferences("household_name", Context.MODE_PRIVATE).all shouldBe emptyMap()
        }

    /** M1-186: a delete whose write fails answers false, so the sign-out fails as a failed clearPersistence does. */
    @Test
    fun aDeleteWhoseWriteFailsAnswersFalse() =
        runTest {
            val real = context.getSharedPreferences("household_name", Context.MODE_PRIVATE)
            val failingDisk =
                object : ContextWrapper(context) {
                    override fun getSharedPreferences(
                        name: String,
                        mode: Int,
                    ): SharedPreferences =
                        object : SharedPreferences by real {
                            override fun edit(): SharedPreferences.Editor = FailingEditor(real.edit())
                        }
                }
            store(on = failingDisk).delete() shouldBe false
        }

    @Test
    fun aFileHoldingOnlyOneOfTheFieldsIsNoCopy() =
        runTest {
            val prefs = context.getSharedPreferences("household_name", Context.MODE_PRIVATE)
            prefs.edit().putString("householdId", "home").commit()
            store().copy() shouldBe null
            prefs
                .edit()
                .clear()
                .putString("name", "Home")
                .commit()
            store().copy() shouldBe null
        }

    @Test
    fun readsAndWritesRunOnTheInjectedDispatcher() =
        runTest {
            var dispatched = 0
            val io =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        dispatched++
                        block.run()
                    }
                }
            val store = store(io)
            store.save(HouseholdNameCopy("home", "Home"))
            dispatched shouldBe 1
            store.copy() shouldBe HouseholdNameCopy("home", "Home")
            dispatched shouldBe 2
            store.delete()
            dispatched shouldBe 3
        }
}

/** An editor whose write to disk fails: [commit] answers false, as Android's does when the file cannot be written. */
private class FailingEditor(
    private val real: SharedPreferences.Editor,
) : SharedPreferences.Editor by real {
    override fun clear(): SharedPreferences.Editor = apply { real.clear() }

    override fun commit() = false
}
