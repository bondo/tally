package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** M2-26 (L18): the last-opened times survive a restart, are pruned to visible lists, and are deleted whole. */
@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreLastOpenedStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())

    @After
    fun stop() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    private fun dataStore(name: String = "times") =
        PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("$name.preferences_pb") }

    private fun store(dataStore: DataStore<Preferences> = dataStore()) = DataStoreLastOpenedStore(dataStore)

    @Test
    fun nothingAtFirst() = runBlocking<Unit> { store().all() shouldBe emptyMap() }

    @Test
    fun aSavedTimeKeepsTheLatestPerList() =
        runBlocking<Unit> {
            val store = store()
            store.save("a", 1) shouldBe true
            store.save("b", 2) shouldBe true
            store.save("a", 3) shouldBe true
            store.all() shouldBe mapOf("a" to 3L, "b" to 2L)
        }

    @Test
    fun theTimesSurviveARestart() =
        runBlocking<Unit> {
            val first = dataStore()
            store(first).save("a", 5)
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            val again =
                PreferenceDataStoreFactory.create(
                    scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
                ) {
                    folder.root.resolve("times.preferences_pb")
                }
            store(again).all() shouldBe mapOf("a" to 5L)
        }

    @Test
    fun retainKeepsOnlyTheVisibleLists() =
        runBlocking<Unit> {
            val store = store()
            store.save("a", 1)
            store.save("b", 2)
            store.save("c", 3)
            store.retain(setOf("b", "x")) shouldBe true
            store.all() shouldBe mapOf("b" to 2L)
            store.retain(emptySet()) shouldBe true
            store.all() shouldBe emptyMap()
        }

    @Test
    fun clearDeletesEveryEntryAlsoWhenThereWasNone() =
        runBlocking<Unit> {
            val store = store()
            store.clear() shouldBe true
            store.save("a", 1)
            store.save("b", 2)
            store.clear() shouldBe true
            store.all() shouldBe emptyMap()
        }

    @Test
    fun aFailedWriteAnswersFalseAndChangesNothing() =
        runBlocking<Unit> {
            val real = dataStore()
            store(real).save("a", 1)
            val failing =
                object : DataStore<Preferences> by real {
                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw java.io.IOException("disk full")
                }
            val store = store(failing)
            store.save("b", 2) shouldBe false
            store.retain(emptySet()) shouldBe false
            store.clear() shouldBe false
            store.all() shouldBe mapOf("a" to 1L)
        }
}
