package dk.bjarkebjarke.tally

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.data.list.FirestoreArchivedLists
import dk.bjarkebjarke.tally.data.list.FirestoreItemOrders
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.list.FirestorePinnedLists
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import dk.bjarkebjarke.tally.list.DataStoreDeletedEntries
import dk.bjarkebjarke.tally.list.DataStoreLastOpenedStore
import dk.bjarkebjarke.tally.list.DataStoreListSortStore
import dk.bjarkebjarke.tally.list.DataStoreQueuedChangeStore
import dk.bjarkebjarke.tally.list.DeletedEntriesModule
import dk.bjarkebjarke.tally.list.ListModule
import dk.bjarkebjarke.tally.list.lastOpenedDataStore
import dk.bjarkebjarke.tally.list.listSortDataStore
import dk.bjarkebjarke.tally.session.DataStoreSessionNoteStore
import dk.bjarkebjarke.tally.session.SessionNoteModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.util.UUID
import javax.inject.Singleton

/**
 * M2-50.3: every test makes its own Hilt graph in the one process, and two DataStores on one file fail, so the graph
 * of a test keeps the last-opened times in a file of its own, and the note of the session (M2-374), so no test sees how
 * another one ended; and the count of the day's deleted entries (M3-12.1.2). Everything else is ListModule's.
 */
@Module
@TestInstallIn(
    components = [SingletonComponent::class],
    replaces = [ListModule::class, SessionNoteModule::class, DeletedEntriesModule::class],
)
object ListTestModule {
    @Provides
    @Singleton
    fun lists(
        session: FirestoreSession,
        notices: SelfHealNotices,
        @ApplicationScope scope: CoroutineScope,
    ): Lists = ListModule.lists(session, notices, scope)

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
                context.preferencesDataStoreFile("last_opened-${UUID.randomUUID()}")
            },
        )

    @Provides
    @Singleton
    fun listSortStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): ListSortStore =
        DataStoreListSortStore(
            listSortDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("list_sort-${UUID.randomUUID()}")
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
                context.preferencesDataStoreFile("queued_changes-${UUID.randomUUID()}")
            },
        )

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

    @Provides
    @Singleton
    fun deletedEntriesStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): DeletedEntriesStore =
        DataStoreDeletedEntries(
            lastOpenedDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("deleted_entries-${UUID.randomUUID()}")
            },
        )
}
