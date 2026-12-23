package dk.bjarkebjarke.tally.household

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholdDetails
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholdStart
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholds
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.trace.SectionTracer
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

/**
 * The household-name copy (M1-132; M1-19 reuses it), the start-up self-heal over Firestore (M1-102, M1-187), bound
 * by M1-186, and the household screen's sources over the same Firestore session and name copy (M1-19.3). GateModule
 * gives the self-heal to the start as its notices; SessionModule's local user data deletes the copy and forgets the
 * notice at every sign-out.
 */
@Module
@InstallIn(SingletonComponent::class)
object HouseholdModule {
    @Provides
    @Singleton
    fun householdNameStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): HouseholdNameStore = PreferencesHouseholdNameStore(context, dispatchers.io)

    /**
     * One per process: a notice stays across the start screen's collections until it is acknowledged, and a finished
     * self-heal runs again only as a recheck. On the app's one [FirestoreSession] and the default Firebase app's Auth.
     */
    @Provides
    @Singleton
    fun selfHealNotices(
        session: FirestoreSession,
        names: HouseholdNameStore,
        @ApplicationScope scope: CoroutineScope,
        tracer: SectionTracer,
    ): SelfHealNotices = SelfHealNotices(FirestoreHouseholdStart(session, names, tracer), names, scope)

    /** M1-32.3: Delete account's household step reads and writes as the self-heal does, on the same session. */
    @Provides
    fun householdStart(
        session: FirestoreSession,
        names: HouseholdNameStore,
        tracer: SectionTracer,
    ): HouseholdStart = FirestoreHouseholdStart(session, names, tracer)

    @Provides
    fun households(
        session: FirestoreSession,
        names: HouseholdNameStore,
    ): Households = FirestoreHouseholds(session, names)

    /** The screens' household reads; a refused one asks the self-heal to check again (M2-117). */
    @Provides
    fun householdDetails(
        session: FirestoreSession,
        names: HouseholdNameStore,
        notices: SelfHealNotices,
        @ApplicationScope scope: CoroutineScope,
    ): HouseholdDetails = RefusalCheckedDetails(FirestoreHouseholdDetails(session, names), notices, scope)

    @Provides
    fun currentMembership(session: FirestoreSession): CurrentMembership = FirestoreCurrentMembership(session)
}
