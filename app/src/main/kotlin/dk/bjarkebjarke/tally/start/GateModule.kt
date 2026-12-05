package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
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
import dk.bjarkebjarke.tally.update.PreferencesMinVersionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf

/**
 * Stand-in bindings for the start-up gates (P10) until their tasks implement them: no update is required, the name is
 * saved, so every gate passes. Each task replaces its own provider: update M1-27 and M1-82 (done), the name gate
 * M1-39.2 (with the name step; M1-39.1 bound the ProfileRepository), notices M1-186 (done). The email-verified gate is
 * Firebase's (M1-129, SessionModule).
 */
@Module
@InstallIn(SingletonComponent::class)
object GateModule {
    /** M1-82: the gate reads `config/app.minVersionCode` through the app's one [FirestoreSession], signed out. */
    @Provides
    fun minVersionRemote(session: FirestoreSession): MinVersionRemote = FirestoreMinVersionRemote(session)

    @Provides
    fun minVersionStore(
        @ApplicationContext context: Context,
    ): MinVersionStore = PreferencesMinVersionStore(context, Dispatchers.IO)

    @Provides
    fun updateGate(
        @ApplicationContext context: Context,
        remote: MinVersionRemote,
        store: MinVersionStore,
    ): UpdateGate {
        val installed =
            PackageInfoCompat.getLongVersionCode(
                context.packageManager.getPackageInfo(context.packageName, 0),
            )
        return MinVersionGate(remote, store, installed)
    }

    @Provides
    fun nameState(): NameState = NameState { flowOf(true) }

    /** M1-39.1: `users/{uid}.name` over Firestore; create account (M1-136) calls it as its saveName step. */
    @Provides
    fun profileRepository(session: FirestoreSession): ProfileRepository = FirestoreProfileRepository(session)

    /** M1-186: the start-up self-heal (HouseholdModule), in place of the stand-in that raised no notice. */
    @Provides
    fun householdNotices(notices: SelfHealNotices): HouseholdNotices = notices
}
