package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.LocalDate

// trace: M3-12.1.2.1

/** M3-12.1.2.1: the day's count of deleted entries survives a restart. */
@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreDeletedEntriesTest {
    @get:Rule val folder = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()
    private val file get() = folder.root.resolve("deleted.preferences_pb")
    private val tenOnThe15th = DeletedEntries(LocalDate.of(2027, 1, 15), 10)

    @After
    fun stop() = scopes.forEach { it.cancel() }

    /** A new process: the one before it is gone, as two DataStores on one file fail. */
    private fun dataStore(): DataStore<Preferences> {
        stop()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()).also { scopes += it }
        return lastOpenedDataStore(scope) { file }
    }

    @Test
    fun theLastSavedDayAndCountSurviveARestart() =
        runBlocking<Unit> {
            DataStoreDeletedEntries(dataStore()).read() shouldBe null
            for ((count, day) in listOf(1_999 to 15, Int.MAX_VALUE to 15, 0 to 16)) {
                val deleted = DeletedEntries(LocalDate.of(2027, 1, day), count)
                DataStoreDeletedEntries(dataStore()).save(deleted)
                DataStoreDeletedEntries(dataStore()).read() shouldBe deleted
            }
        }

    @Test
    fun aCorruptFileIsNoCountAndTheNextSaveReplacesIt() =
        runBlocking<Unit> {
            file.writeBytes(byteArrayOf(0x0a, 0x7f, 0x01, 0x02))
            val entries = DataStoreDeletedEntries(dataStore())
            entries.read() shouldBe null
            entries.save(tenOnThe15th)
            entries.read() shouldBe tenOnThe15th
        }

    @Test
    fun aDiskThatFailsIsNoCountAndDoesNotStopThePass() =
        runBlocking<Unit> {
            val real = dataStore()
            DataStoreDeletedEntries(real).save(tenOnThe15th)
            val failing =
                object : DataStore<Preferences> by real {
                    override val data = flow<Preferences> { throw IOException("unreadable") }

                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("disk full")
                }
            DataStoreDeletedEntries(failing).read() shouldBe null
            DataStoreDeletedEntries(failing).save(tenOnThe15th.copy(count = 20))
            DataStoreDeletedEntries(real).read() shouldBe tenOnThe15th
        }
}
