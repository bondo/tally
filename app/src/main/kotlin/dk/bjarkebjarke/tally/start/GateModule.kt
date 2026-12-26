package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.data.account.FirestoreNameState
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.data.config.FirestoreMinVersionRemote
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.config.MinVersionGate
import dk.bjarkebjarke.tally.domain.config.MinVersionRemote
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.update.PreferencesMinVersionStore
import dk.bjarkebjarke.tally.update.minVersionDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

/**
 * The start-up gates (P10): the update gate (M1-27, M1-82), the name gate and the name's repository (M1-39.1, M1-39.2)
 * and the notices (M1-186). The email-verified gate is Firebase's (M1-129, SessionModule).
 */
@Module
@InstallIn(SingletonComponent::class)
object GateModule {
    /** M1-82: the gate reads `config/app.minVersionCode` through the app's one [FirestoreSession], signed out. */
    @Provides
    fun minVersionRemote(session: FirestoreSession): MinVersionRemote = FirestoreMinVersionRemote(session)

    /** M1-27.1 (#344): the last minimum read, in a Preferences DataStore file of its own (one DataStore per file). */
    @Provides
    @Singleton
    fun minVersionStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): MinVersionStore =
        PreferencesMinVersionStore(
            minVersionDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("min_version")
            },
            dispatchers.io,
        )

    @Provides
    fun updateGate(
        @ApplicationContext context: Context,
        remote: MinVersionRemote,
        store: MinVersionStore,
        rechecks: UpdateRechecks,
    ): UpdateGate {
        val installed =
            PackageInfoCompat.getLongVersionCode(
                context.packageManager.getPackageInfo(context.packageName, 0),
            )
        return rechecks.rechecked(MinVersionGate(remote, store, installed))
    }

    /** M1-39.2: whether `users/{uid}.name` is saved, over Firestore, in place of the stand-in that said always. */
    @Provides
    fun nameState(session: FirestoreSession): NameState = FirestoreNameState(session)

    /** M1-39.1: `users/{uid}.name` over Firestore; create account (M1-136) calls it as its saveName step. */
    @Provides
    fun profileRepository(session: FirestoreSession): ProfileRepository = FirestoreProfileRepository(session)

    /** M1-186: the start-up self-heal (HouseholdModule), in place of the stand-in that raised no notice. */
    @Provides
    fun householdNotices(notices: SelfHealNotices): HouseholdNotices = notices
}

/**
 * M2-79: the one [UpdateRechecks] of the app: the open list and the household screen ask it, and [GateModule]'s update
 * gate reads again. Its own module, so tests that replace the gates keep it.
 */
@Module
@InstallIn(SingletonComponent::class)
object UpdateRecheckModule {
    @Provides
    @Singleton
    fun updateRechecks(): UpdateRechecks = UpdateRechecks()
}
