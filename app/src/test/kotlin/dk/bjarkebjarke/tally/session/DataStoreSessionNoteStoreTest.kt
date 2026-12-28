package dk.bjarkebjarke.tally.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.list.lastOpenedDataStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

// trace: M2-374 AUTH-02.2 AUTH-02.3

/** M2-374: the note of the session survives a restart, so its end is told of also after the process stopped. */
@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreSessionNoteStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun stop() = scopes.forEach { it.cancel() }

    private fun dataStore(): DataStore<Preferences> {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()).also { scopes += it }
        return lastOpenedDataStore(scope) { folder.root.resolve("note.preferences_pb") }
    }

    @Test
    fun everyNoteSurvivesARestartAndIsWhatTheNextChangeStartsFrom() =
        runBlocking<Unit> {
            var last: SessionNote? = null
            for (note in SessionNote.entries + null) {
                val store = DataStoreSessionNoteStore(dataStore())
                store.note().first() shouldBe last
                store.update { was -> note.also { was shouldBe last } } shouldBe true
                store.note().first() shouldBe note
                last = note
                stop()
            }
            val file = dataStore()
            file.data.first().asMap() shouldBe emptyMap()
            file.edit { it[stringPreferencesKey("session")] = "a word of another app version" }
            DataStoreSessionNoteStore(file).note().first() shouldBe null
        }

    @Test
    fun aFailedWriteAnswersFalseAndAnUnreadableFileIsNoNote() =
        runBlocking<Unit> {
            val failing =
                object : DataStore<Preferences> {
                    override val data = flow<Preferences> { throw IOException("read") }

                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("disk full")
                }
            val store = DataStoreSessionNoteStore(failing)
            store.update { SessionNote.Ended } shouldBe false
            store.note().first() shouldBe null
        }
}
