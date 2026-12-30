package dk.bjarkebjarke.tally.list

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext

// trace: M3-12.1.2.1

/** M3-12.1.2.1: the day's count of deleted entries survives a restart. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PreferencesDeletedEntriesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun TestScope.entries() = PreferencesDeletedEntries(context, UnconfinedTestDispatcher(testScheduler))

    @Test
    fun theLastSavedDayAndCountAreReadBackByANewStore() =
        runTest {
            entries().read() shouldBe null
            for (deleted in listOf(1_999 to 15, Int.MAX_VALUE to 15, 0 to 16)) {
                val (count, day) = deleted
                entries().save(DeletedEntries(LocalDate.of(2027, 1, day), count))
                entries().read() shouldBe DeletedEntries(LocalDate.of(2027, 1, day), count)
            }
        }

    /** A process that ends right after a page was sent must not forget it, as it can with an apply. */
    @Test
    fun aSaveIsWrittenToDiskBeforeItReturns() =
        runTest {
            val disk = CommitsOnly(context)
            val entries = PreferencesDeletedEntries(disk, UnconfinedTestDispatcher(testScheduler))
            entries.save(DeletedEntries(LocalDate.of(2027, 1, 15), 10))
            disk.commits shouldBe 1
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
            val entries = PreferencesDeletedEntries(context, io)
            entries.save(DeletedEntries(LocalDate.of(2027, 1, 15), 1))
            dispatched shouldBe 1
            entries.read() shouldBe DeletedEntries(LocalDate.of(2027, 1, 15), 1)
            dispatched shouldBe 2
        }
}

/** A context that counts the commits of its preferences, and whose preferences refuse an apply. */
private class CommitsOnly(
    context: Context,
) : ContextWrapper(context) {
    var commits = 0

    override fun getSharedPreferences(
        name: String,
        mode: Int,
    ): SharedPreferences {
        val real = baseContext.getSharedPreferences(name, mode)
        return object : SharedPreferences by real {
            override fun edit() = editor(real.edit())
        }
    }

    private fun editor(real: SharedPreferences.Editor) =
        object : SharedPreferences.Editor by real {
            override fun commit() = real.commit().also { commits++ }

            override fun apply() = error("an apply returns before the write")
        }
}
