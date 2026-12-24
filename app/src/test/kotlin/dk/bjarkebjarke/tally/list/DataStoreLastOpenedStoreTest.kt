package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.random.Random

// trace: M2-26

private const val SAMPLES = 100
private const val WAIT_MS = 5_000L

/** M2-26 (L18): the last-opened times survive a restart, are pruned to visible lists, and are deleted whole. */
@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreLastOpenedStoreTest {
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
        name: String = "times${files++}",
    ) = lastOpenedDataStore(scope) { folder.root.resolve("$name.preferences_pb") }

    private fun store(dataStore: DataStore<Preferences> = dataStore()) = DataStoreLastOpenedStore(dataStore)

    @Test
    fun nothingAtFirst() = runBlocking<Unit> { store().all() shouldBe emptyMap() }

    @Test
    fun timesEmitsTheStoredTimesAgainAfterEachWrite() =
        runBlocking<Unit> {
            val store = store()
            store.save("a", 1)
            store.times().first() shouldBe mapOf("a" to 1L)
            val later = async(start = CoroutineStart.UNDISPATCHED) { store.times().first { it["a"] == 3L } }
            store.save("a", 3)
            withTimeout(WAIT_MS) { later.await() } shouldBe mapOf("a" to 3L)
        }

    @Test
    fun aSavedTimeKeepsTheLatestPerList() =
        runBlocking<Unit> {
            val store = store()
            store.save("a", 1) shouldBe true
            store.save("b", 2) shouldBe true
            store.save("a", 3) shouldBe true
            store.all() shouldBe mapOf("a" to 3L, "b" to 2L)
        }

    /** Property: the latest open of each list wins; retain keeps exactly the visible lists among those opened. */
    @Test
    fun openingKeepsTheLatestTimePerListAndRetainKeepsExactlyTheVisibleLists() =
        runBlocking<Unit> {
            val random = Random(26)
            repeat(SAMPLES) {
                val opens = List(random.nextInt(9)) { "list${random.nextInt(5)}" }
                val visible = List(random.nextInt(6)) { "list${random.nextInt(5)}" }.toSet()
                val scope = newScope()
                val store = store(dataStore(scope))
                opens.forEachIndexed { at, id -> store.save(id, at.toLong()) shouldBe true }
                store.all() shouldBe opens.withIndex().associate { (at, id) -> id to at.toLong() }

                store.retain(visible) shouldBe true

                store.all().keys shouldBe opens.toSet().intersect(visible)
                scope.cancel()
            }
        }

    @Test
    fun theTimesSurviveARestart() =
        runBlocking<Unit> {
            val first = newScope()
            store(dataStore(first, "times")).save("a", 5)
            first.cancel()
            store(dataStore(name = "times")).all() shouldBe mapOf("a" to 5L)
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
                        throw IOException("disk full")
                }
            val store = store(failing)
            store.save("b", 2) shouldBe false
            store.retain(emptySet()) shouldBe false
            store.clear() shouldBe false
            store.all() shouldBe mapOf("a" to 1L)
        }

    // trace: M2-170 ITEM-05.6
    @Test
    fun everyFilterSurvivesARestartPerList() =
        runBlocking<Unit> {
            val first = newScope()
            val written = store(dataStore(first, "filters"))
            written.filter("a") shouldBe ItemFilter.ALL
            written.saveFilter("a", ItemFilter.MISSING) shouldBe true
            written.saveFilter("b", ItemFilter.HAVE) shouldBe true
            written.saveFilter("c", ItemFilter.MISSING) shouldBe true
            written.saveFilter("c", ItemFilter.ALL) shouldBe true
            first.cancel()
            val read = store(dataStore(name = "filters"))
            listOf("a", "b", "c").map { read.filter(it) } shouldBe
                listOf(ItemFilter.MISSING, ItemFilter.HAVE, ItemFilter.ALL)
        }

    @Test
    fun aFilterIsNotATimeAndRetainAndClearTakeItWithItsList() =
        runBlocking<Unit> {
            val store = store()
            store.save("a", 1)
            store.saveFilter("a", ItemFilter.HAVE)
            store.saveFilter("gone", ItemFilter.MISSING)
            store.all() shouldBe mapOf("a" to 1L)

            store.retain(setOf("a")) shouldBe true
            store.filter("a") shouldBe ItemFilter.HAVE
            store.filter("gone") shouldBe ItemFilter.ALL
            store.all() shouldBe mapOf("a" to 1L)

            store.clear() shouldBe true
            store.filter("a") shouldBe ItemFilter.ALL
        }

    @Test
    fun anUnknownStoredFilterAndAFailedReadOrWriteMeanAll() =
        runBlocking<Unit> {
            val real = dataStore()
            real.edit { it[stringPreferencesKey("filter/a")] = "SOMETHING_NEWER" }
            store(real).filter("a") shouldBe ItemFilter.ALL
            failingReads(IOException("unreadable")).filter("a") shouldBe ItemFilter.ALL
            val failing =
                object : DataStore<Preferences> by real {
                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("disk full")
                }
            store(failing).saveFilter("a", ItemFilter.HAVE) shouldBe false
        }

    private fun failingReads(error: Throwable): DataStoreLastOpenedStore {
        val real = dataStore()
        return store(
            object : DataStore<Preferences> by real {
                override val data = flow<Preferences> { throw error }
            },
        )
    }

    @Test
    fun anUnreadableFileIsNoTimesInTheFlow() =
        runBlocking<Unit> { failingReads(IOException("read")).times().first() shouldBe emptyMap() }

    @Test
    fun otherReadErrorsAreNotSwallowedByTheFlow() =
        runBlocking<Unit> {
            shouldThrow<IllegalStateException> { failingReads(IllegalStateException("bug")).times().first() }
        }

    private fun corruptStore(): DataStoreLastOpenedStore {
        folder.root.resolve("bad.preferences_pb").writeBytes(byteArrayOf(0x0a, 0x7f, 0x01, 0x02))
        return store(dataStore(name = "bad"))
    }

    /** R1-01: a corrupt file is no times, and the sign-out's clear replaces it instead of failing for good. */
    @Test
    fun aCorruptFileReadsAsNoTimes() = runBlocking<Unit> { corruptStore().all() shouldBe emptyMap() }

    @Test
    fun aCorruptFileIsReplacedByClearAndByASave() =
        runBlocking<Unit> {
            val store = corruptStore()
            store.clear() shouldBe true
            store.all() shouldBe emptyMap()
            store.save("a", 1) shouldBe true
            store.all() shouldBe mapOf("a" to 1L)
        }

    @Test
    fun aSaveOverACorruptFileWorks() =
        runBlocking<Unit> {
            val store = corruptStore()
            store.save("a", 1) shouldBe true
            store.all() shouldBe mapOf("a" to 1L)
        }
}
