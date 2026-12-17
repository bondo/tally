package dk.bjarkebjarke.tally.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineDispatcher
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
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

// trace: M1-27 START-01.3
// trace: M1-27.1

private const val SAMPLES = 100
private const val MAX_CODE = 10_000L

/** M1-27 / M1-27.1 (#344): the last minimum read survives a restart, in a Preferences DataStore. */
@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesMinVersionStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()
    private var files = 0

    @After
    fun stop() {
        scopes.forEach { it.cancel() }
    }

    private fun newScope() = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()).also { scopes += it }

    private fun dataStore(
        scope: CoroutineScope = newScope(),
        name: String = "min${files++}",
    ) = minVersionDataStore(scope) { folder.root.resolve("$name.preferences_pb") }

    private fun store(
        dataStore: DataStore<Preferences> = dataStore(),
        io: CoroutineDispatcher = UnconfinedTestDispatcher(),
    ) = PreferencesMinVersionStore(dataStore, io)

    @Test
    fun nothingRememberedAtFirst() = runBlocking<Unit> { store().last() shouldBe null }

    @Test
    fun aSavedMinimumIsReadBackByANewStore() =
        runBlocking<Unit> {
            val dataStore = dataStore()
            store(dataStore).save(42L)
            store(dataStore).last() shouldBe 42L
        }

    @Test
    fun theMinimumSurvivesARestart() =
        runBlocking<Unit> {
            val first = newScope()
            store(dataStore(first, "min")).save(42L)
            first.cancel()
            store(dataStore(name = "min")).last() shouldBe 42L
        }

    @Test
    fun savingNoMinimumForgetsTheOldOne() =
        runBlocking<Unit> {
            val store = store()
            store.save(42L)
            store.save(null)
            store.last() shouldBe null
        }

    @Test
    fun theZeroMinimumIsRemembered() =
        runBlocking<Unit> {
            val store = store()
            store.save(0L)
            store.last() shouldBe 0L
        }

    /** Property: the last save wins, for any sequence of minimums and no-minimums. */
    private fun randomSave(random: Random): Long? = if (random.nextInt(4) == 0) null else random.nextLong(MAX_CODE)

    @Test
    fun theLastSaveWins() =
        runBlocking<Unit> {
            val random = Random(271)
            repeat(SAMPLES) {
                val saves = List(1 + random.nextInt(6)) { randomSave(random) }
                val store = store()
                saves.forEach { code -> store.save(code) }
                store.last() shouldBe saves.last()
            }
        }

    /** R1-02: the file is read and written on the injected IO dispatcher, not on the caller (Main). */
    @Test
    fun readsAndWritesRunOnTheInjectedDispatcher() =
        runBlocking<Unit> {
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
            val store = store(io = io)
            store.save(7L)
            val afterSave = dispatched
            afterSave shouldBeGreaterThan 0 // the DataStore resumes on it too, so the count is not exact
            store.last() shouldBe 7L
            dispatched shouldBeGreaterThan afterSave
        }

    /** A corrupt file reads as no minimum, and a save replaces it: the gate then uses what it reads online. */
    @Test
    fun aCorruptFileReadsAsNoMinimumAndASaveReplacesIt() =
        runBlocking<Unit> {
            folder.root.resolve("bad.preferences_pb").writeBytes(byteArrayOf(0x0a, 0x7f, 0x01, 0x02))
            val store = store(dataStore(name = "bad"))
            store.last() shouldBe null
            store.save(5L)
            store.last() shouldBe 5L
        }

    @Test
    fun anUnreadableFileIsNoMinimum() =
        runBlocking<Unit> {
            val real = dataStore()
            val failing =
                object : DataStore<Preferences> by real {
                    override val data = flow<Preferences> { throw IOException("read") }
                }
            store(failing).last() shouldBe null
        }

    @Test
    fun aFailedWriteDoesNotThrowAndChangesNothing() =
        runBlocking<Unit> {
            val real = dataStore()
            store(real).save(1L)
            val failing =
                object : DataStore<Preferences> by real {
                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("disk full")
                }
            store(failing).save(2L)
            store(real).last() shouldBe 1L
        }
}
