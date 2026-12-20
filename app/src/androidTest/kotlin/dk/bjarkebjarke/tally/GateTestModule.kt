package dk.bjarkebjarke.tally

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.config.MinVersionRemote
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.start.GateModule
import dk.bjarkebjarke.tally.update.PreferencesMinVersionStore
import dk.bjarkebjarke.tally.update.minVersionDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.util.UUID
import javax.inject.Singleton

/**
 * M1-27.1 (R2-01): every test makes its own Hilt graph in the one process, and two DataStores on one file fail, so the
 * graph of a test keeps the last minimum read in a file of its own (as ListTestModule does for the list stores).
 * Everything else is GateModule's.
 */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [GateModule::class])
object GateTestModule {
    @Provides
    fun minVersionRemote(session: FirestoreSession): MinVersionRemote = GateModule.minVersionRemote(session)

    @Provides
    @Singleton
    fun minVersionStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): MinVersionStore =
        PreferencesMinVersionStore(
            minVersionDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("min_version-${UUID.randomUUID()}")
            },
            dispatchers.io,
        )

    @Provides
    fun updateGate(
        @ApplicationContext context: Context,
        remote: MinVersionRemote,
        store: MinVersionStore,
        rechecks: UpdateRechecks,
    ): UpdateGate = GateModule.updateGate(context, remote, store, rechecks)

    @Provides
    fun nameState(session: FirestoreSession): NameState = GateModule.nameState(session)

    @Provides
    fun profileRepository(session: FirestoreSession): ProfileRepository = GateModule.profileRepository(session)

    @Provides
    fun householdNotices(notices: SelfHealNotices): HouseholdNotices = GateModule.householdNotices(notices)
}
