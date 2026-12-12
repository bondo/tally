package dk.bjarkebjarke.tally.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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

// trace: M1-27 START-01.3

/** M1-27: the last minimum read survives a restart, so an offline start can still use it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PreferencesMinVersionStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun TestScope.store(io: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler)) =
        PreferencesMinVersionStore(context, io)

    @Test
    fun nothingRememberedAtFirst() =
        runTest {
            store().last() shouldBe null
        }

    @Test
    fun aSavedMinimumIsReadBackByANewStore() =
        runTest {
            store().save(42L)
            store().last() shouldBe 42L
        }

    @Test
    fun savingNoMinimumForgetsTheOldOne() =
        runTest {
            val store = store()
            store.save(42L)
            store.save(null)
            store.last() shouldBe null
        }

    @Test
    fun theZeroMinimumIsRemembered() =
        runTest {
            val store = store()
            store.save(0L)
            store.last() shouldBe 0L
        }

    /** R1-02: the file is read and written on the injected IO dispatcher, not on the caller (Main). */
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
            store.save(7L)
            dispatched shouldBe 1
            store.last() shouldBe 7L
            dispatched shouldBe 2
        }
}
