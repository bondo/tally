package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.Wanted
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
import java.time.Instant

// trace: M2-213
// trace: M2-213.4.1

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreQueuedChangeStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun stop() = scopes.forEach { it.cancel() }

    private fun dataStore(): DataStore<Preferences> {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()).also { scopes += it }
        return lastOpenedDataStore(scope) { folder.root.resolve("queued.preferences_pb") }
    }

    private val changes =
        listOf(
            Wanted(),
            Wanted(there = false),
            Wanted(have = true),
            Wanted(have = false, was = Instant.ofEpochSecond(9, 1)),
        ).mapIndexed { n, wanted -> QueuedChange("run/$n", "l$n", "i$n".takeIf { n > 0 }, wanted, refused = n == 1) }

    @Test
    fun everyKindOfChangeSurvivesARestart() =
        runBlocking<Unit> {
            DataStoreQueuedChangeStore(dataStore()).update { it + changes } shouldBe true
            stop()
            val store = DataStoreQueuedChangeStore(dataStore())
            store.all() shouldBe changes
            store.update { emptyList() } shouldBe true
            store.all() shouldBe emptyList()
        }

    @Test
    fun aLineItCannotReadIsDroppedAndTheOthersStay() =
        runBlocking<Unit> {
            val file = dataStore()
            val store = DataStoreQueuedChangeStore(file)
            store.update { changes }
            val key = stringPreferencesKey("queued")
            file.edit { it[key] = "a line of another app version\n${it[key]}\n- - - true - -\n1 l i true - soon" }
            store.all() shouldBe changes
            file.edit { it[key] = "1 l i true - -" } // written before a change could be refused (M2-213.4.1)
            store.all() shouldBe listOf(QueuedChange("1", "l", "i", Wanted()))
        }

    @Test
    fun aFailedWriteAnswersFalseAndAnUnreadableFileIsNoChanges() =
        runBlocking<Unit> {
            val failing =
                object : DataStore<Preferences> {
                    override val data = flow<Preferences> { throw IOException("read") }

                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("disk full")
                }
            val store = DataStoreQueuedChangeStore(failing)
            store.update { changes } shouldBe false
            store.all() shouldBe emptyList()
        }
}
