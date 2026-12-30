package dk.bjarkebjarke.tally.list

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

// trace: M3-12.1.2 ITEM-06.10

/** M3-12.1.2: the day's count of deleted entries survives a restart. */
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
}
