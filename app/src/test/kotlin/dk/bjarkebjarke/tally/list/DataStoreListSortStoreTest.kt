package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

// trace: M2-96 LIST-01.7
// trace: M2-198.1 LIST-07.3

/** M2-96: the Lists screen's order choice is kept on the device and survives a restart. */
@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreListSortStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun stop() {
        scopes.forEach { it.cancel() }
    }

    private fun newScope() = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()).also { scopes += it }

    private fun dataStore(scope: CoroutineScope = newScope()) =
        listSortDataStore(scope) { folder.root.resolve("sort.preferences_pb") }

    @Test
    fun withNothingStoredTheChoiceIsLastOpened() =
        runBlocking<Unit> {
            DataStoreListSortStore(dataStore()).choice().first() shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun aSavedChoiceIsReadBackAndTheLatestWins() =
        runBlocking<Unit> {
            val store = DataStoreListSortStore(dataStore())
            store.save(ListSort.NAME) shouldBe true
            store.choice().first() shouldBe ListSort.NAME
            store.save(ListSort.LAST_OPENED) shouldBe true
            store.choice().first() shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun theChoiceSurvivesARestart() =
        runBlocking<Unit> {
            val first = newScope()
            DataStoreListSortStore(dataStore(first)).save(ListSort.NAME) shouldBe true
            first.cancel()
            DataStoreListSortStore(dataStore()).choice().first() shouldBe ListSort.NAME
        }

    @Test
    fun anUnknownStoredValueIsLastOpened() =
        runBlocking<Unit> {
            val real = dataStore()
            real.edit { it[stringPreferencesKey("list_sort")] = "newest" }
            DataStoreListSortStore(real).choice().first() shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun aFailedWriteAnswersFalseAndAnUnreadableFileIsLastOpened() =
        runBlocking<Unit> {
            val real = dataStore()
            val failing =
                object : DataStore<Preferences> by real {
                    override val data = kotlinx.coroutines.flow.flow<Preferences> { throw IOException("unreadable") }

                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("disk full")
                }
            val store = DataStoreListSortStore(failing)
            store.save(ListSort.NAME) shouldBe false
            store.choice().first() shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun withNothingStoredAllTypesAreShown() =
        runBlocking<Unit> {
            DataStoreListSortStore(dataStore()).shownType().first() shouldBe ListTypeFilter.ALL
        }

    @Test
    fun theShownTypeSurvivesARestartBesideTheOrderAndTheLatestWins() =
        runBlocking<Unit> {
            val first = newScope()
            val store = DataStoreListSortStore(dataStore(first))
            store.save(ListSort.NAME) shouldBe true
            store.saveShownType(ListTypeFilter.PLAIN) shouldBe true
            store.saveShownType(ListTypeFilter.COLLECTION) shouldBe true
            first.cancel()
            val restarted = DataStoreListSortStore(dataStore())
            restarted.shownType().first() shouldBe ListTypeFilter.COLLECTION
            restarted.choice().first() shouldBe ListSort.NAME
        }

    @Test
    fun anUnknownStoredTypeIsAll() =
        runBlocking<Unit> {
            val real = dataStore()
            real.edit { it[stringPreferencesKey("list_type")] = "trip" }
            DataStoreListSortStore(real).shownType().first() shouldBe ListTypeFilter.ALL
        }

    @Test
    fun aTypeThatCannotBeWrittenAnswersFalseAndAnUnreadableFileIsAll() =
        runBlocking<Unit> {
            val real = dataStore()
            val failing =
                object : DataStore<Preferences> by real {
                    override val data = kotlinx.coroutines.flow.flow<Preferences> { throw IOException("unreadable") }

                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("disk full")
                }
            val store = DataStoreListSortStore(failing)
            store.saveShownType(ListTypeFilter.PLAIN) shouldBe false
            store.shownType().first() shouldBe ListTypeFilter.ALL
        }
}
