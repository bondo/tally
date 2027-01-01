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
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.data.list.FirestoreArchivedLists
import dk.bjarkebjarke.tally.data.list.FirestoreItemOrders
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.data.list.FirestorePinnedLists
import dk.bjarkebjarke.tally.data.list.FirestoreServerCopy
import dk.bjarkebjarke.tally.data.list.FirestoreServerListIds
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.ServerListIds
import dk.bjarkebjarke.tally.household.RefusalCheckedLists
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.time.Clock
import javax.inject.Singleton

/**
 * The lists and their items over the app's Firestore session (M2-29; M2-18; M2-31), and the last-opened times
 * (M2-26, L18) in one app-private
 * DataStore file per process (two DataStores on one file fail), on the injected io dispatcher.
 * SessionModule's local user data deletes the times at every sign-out.
 */
@Module
@InstallIn(SingletonComponent::class)
object ListModule {
    @Provides
    @Singleton
    fun lists(
        session: FirestoreSession,
        notices: SelfHealNotices,
        @ApplicationScope scope: CoroutineScope,
    ): Lists = RefusalCheckedLists(FirestoreLists(session), notices, scope)

    @Provides
    @Singleton
    fun items(session: FirestoreSession): Items = FirestoreItems(session)

    @Provides
    @Singleton
    fun itemOrders(session: FirestoreSession): ItemOrders = FirestoreItemOrders(session)

    @Provides
    @Singleton
    fun pinnedLists(session: FirestoreSession): PinnedLists = FirestorePinnedLists(session)

    @Provides
    @Singleton
    fun archivedLists(session: FirestoreSession): ArchivedLists = FirestoreArchivedLists(session)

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

    /** The Lists screen's order and type choices (M2-96): device settings in a file of their own, kept at sign-out. */
    @Provides
    @Singleton
    fun listSortStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): ListSortStore =
        DataStoreListSortStore(
            listSortDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("list_sort")
            },
        )

    @Provides
    @Singleton
    fun queuedChangeStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): QueuedChangeStore =
        DataStoreQueuedChangeStore(
            lastOpenedDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("queued_changes")
            },
        )
}

/** A module of its own: the instrumented tests replace [ListModule], and these need nothing of theirs (M2-175). */
@Module
@InstallIn(SingletonComponent::class)
object ListStartModule {
    /** The phone's clock (M3-12.1.2.2). */
    @Provides
    fun clock(): Clock = Clock.systemUTC()

    @Provides
    fun serverListIds(session: FirestoreSession): ServerListIds = FirestoreServerListIds(session)

    @Provides
    fun lastOpenedPrune(
        lists: ServerListIds,
        store: LastOpenedStore,
    ) = LastOpenedPrune(lists, store)

    @Provides
    @Singleton
    fun queuedRecord(
        store: QueuedChangeStore,
        @ApplicationScope scope: CoroutineScope,
    ) = QueuedRecord(store, scope)

    @Provides
    @Singleton
    fun lostAfterRestart(
        record: QueuedRecord,
        session: FirestoreSession,
        network: ConnectivityUpdates,
    ) = LostAfterRestart(record, FirestoreServerCopy(session), network)
}

/** A module of its own: the instrumented tests replace it, as two DataStores on one file fail (M3-12.1.2). */
@Module
@InstallIn(SingletonComponent::class)
object DeletedEntriesModule {
    @Provides
    @Singleton
    fun deletedEntriesStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): DeletedEntriesStore =
        DataStoreDeletedEntries(
            lastOpenedDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("deleted_entries")
            },
        )
}

/**
 * The last-opened DataStore over [file], one way for the app and its tests. A corrupt file is replaced by an empty one
 * (R1-01): the times only order the lists and a lost filter shows everything, and a file that can never be cleared
 * would fail every sign-out.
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
