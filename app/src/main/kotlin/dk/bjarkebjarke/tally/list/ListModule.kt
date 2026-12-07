package dk.bjarkebjarke.tally.list

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.io.File
import javax.inject.Singleton

/**
 * The last-opened times (M2-26, L18) in one app-private DataStore file per process (two DataStores on one file fail),
 * on the injected io dispatcher. SessionModule's local user data deletes them at every sign-out.
 */
@Module
@InstallIn(SingletonComponent::class)
object ListModule {
    @Provides
    @Singleton
    fun lastOpenedStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): LastOpenedStore =
        DataStoreLastOpenedStore(
            lastOpenedDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("last_opened")
            },
        )
}

/**
 * The last-opened DataStore over [file], one way for the app and its tests. A corrupt file is replaced by an empty one
 * (R1-01): the times only order the lists, and a file that can never be cleared would fail every sign-out.
 */
fun lastOpenedDataStore(
    scope: CoroutineScope,
    file: () -> File,
): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
        produceFile = file,
    )
