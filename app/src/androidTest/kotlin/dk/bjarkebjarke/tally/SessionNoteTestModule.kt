package dk.bjarkebjarke.tally

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import dk.bjarkebjarke.tally.list.lastOpenedDataStore
import dk.bjarkebjarke.tally.session.DataStoreSessionNoteStore
import dk.bjarkebjarke.tally.session.SessionNoteModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.util.UUID
import javax.inject.Singleton

/** M2-374: the note in a file of each test's own, as [ListTestModule]'s, so no test sees how another one ended. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [SessionNoteModule::class])
object SessionNoteTestModule {
    @Provides
    @Singleton
    fun sessionNoteStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): SessionNoteStore =
        DataStoreSessionNoteStore(
            lastOpenedDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("session_note-${UUID.randomUUID()}")
            },
        )
}
