package dk.bjarkebjarke.tally.session

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import androidx.credentials.CredentialManager
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.data.session.CredentialManagerGoogleCredentials
import dk.bjarkebjarke.tally.data.session.FirebaseAuthentication
import dk.bjarkebjarke.tally.data.session.FirebasePasswordAuthentication
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.PendingSecondFactor
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.CrashReports
import dk.bjarkebjarke.tally.domain.account.CrashReportsLocalUserData
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.account.DeletionMarkerLocalUserData
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.HouseholdLocalUserData
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.LastOpenedLocalUserData
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.ClearBeforeSignIn
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.SessionEnds
import dk.bjarkebjarke.tally.domain.session.SessionNoteLocalUserData
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.list.PreferencesDeletedEntries
import dk.bjarkebjarke.tally.list.lastOpenedDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.util.Optional
import javax.inject.Inject
import javax.inject.Singleton

/** What the phone notes of the session itself (M2-374): the [note], and the [deletion] of the account (M1-32.4). */
class SessionMarks
    @Inject
    constructor(
        val note: SessionNoteStore,
        val deletion: DeletionMarker,
    )

/**
 * The session (AUTH-02) and what Google sign-in (AUTH-01) and sign-out (AUTH-03) are built from: Firebase Auth,
 * Firestore and Credential Manager from `:core:data` (M1-88), in place of the M1-60 stand-in. One
 * [FirebaseAuthentication] is both the session state the start routes on and the sign-in; one [FirestoreSession] is
 * both the copy sign-out deletes and every repository's Firestore, so its no-argument constructor holds the app's only
 * `FirebaseFirestore.getInstance` (M1-67). Firebase is first called when the first of them is injected, after
 * TallyApplication installed App Check (M1-26). A test replaces this module with fakes and keeps
 * [SignInAndSignOutModule].
 */
@Module
@InstallIn(SingletonComponent::class)
object SessionModule {
    @Provides
    @Singleton
    fun firebaseAuthentication(pending: PendingSecondFactor): FirebaseAuthentication = FirebaseAuthentication(pending)

    @Provides
    fun sessionState(authentication: FirebaseAuthentication): SessionState = authentication

    /** The Account screen's profile (M1-25). */
    @Provides
    fun accountProfiles(authentication: FirebaseAuthentication): AccountProfiles = authentication

    @Provides
    fun authentication(authentication: FirebaseAuthentication): Authentication = authentication

    /** Email and password (M1-121) and the email-verified start gate (M1-129), on the same default app's Auth. */
    @Provides
    @Singleton
    fun firebasePasswordAuthentication(pending: PendingSecondFactor): FirebasePasswordAuthentication =
        FirebasePasswordAuthentication(pending)

    @Provides
    fun passwordAuthentication(authentication: FirebasePasswordAuthentication): PasswordAuthentication = authentication

    /** The code step (M2-49.3.2) completes whatever waits in [PendingSecondFactor], which the sign-ins share. */
    @Provides
    fun secondFactorResolver(authentication: FirebasePasswordAuthentication): SecondFactorResolver = authentication

    /** The gate reads the ID token that Continue (reloadEmailVerified) renews, so both are one instance. */
    @Provides
    fun emailVerification(authentication: FirebasePasswordAuthentication): EmailVerification = authentication

    @Provides
    @Singleton
    fun firestoreSession(
        emulator: Optional<FirestoreEmulator>,
        @ApplicationScope scope: CoroutineScope,
        queued: QueuedRecord,
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): FirestoreSession {
        val budget = HistoryBudget(PreferencesDeletedEntries(context, dispatchers.io))
        val freeSpace = { StatFs(context.dataDir.path).availableBytes }
        return FirestoreSession(emulator.orElse(null), freeSpace, scope, queued, budget)
    }

    /**
     * M1-186: the sign-out's clear also deletes the household-name copy and the notice; M2-26: then the last-opened
     * times. M2-132: before all of it, "Send crash reports" goes off. After all of it, as SessionEnds counts on, the
     * note of the open session goes (M2-374), then the marker (M1-32.4).
     */
    @Provides
    fun localUserData(
        session: FirestoreSession,
        notices: SelfHealNotices,
        lastOpened: LastOpenedStore,
        marks: SessionMarks,
        crashReports: CrashReports,
    ): LocalUserData {
        val lists = LastOpenedLocalUserData(HouseholdLocalUserData(session, notices), lastOpened)
        val all = CrashReportsLocalUserData(lists, crashReports)
        return DeletionMarkerLocalUserData(SessionNoteLocalUserData(all, marks.note), marks.deletion)
    }

    /** The account picker opens in MainActivity while it is started ([StartedActivity]). */
    @Provides
    @Singleton
    fun googleCredentials(
        @ApplicationContext context: Context,
        started: StartedActivity,
    ): GoogleCredentials =
        CredentialManagerGoogleCredentials(
            CredentialManager.create(context),
            started,
            CredentialManagerGoogleCredentials.webClientId(context),
        )
}

/**
 * Google sign-in, sign-out, the signed-out cleanup and the password account over the graph's session bindings:
 * [SessionModule]'s, or a test's fakes.
 */
@Module
@InstallIn(SingletonComponent::class)
object SignInAndSignOutModule {
    /**
     * One for the app, on the phone's monotonic clock (not the wall clock, which the user can set): its Send again
     * limits span the sign-up and the "check your email" screens (M1-15).
     */
    @Provides
    @Singleton
    fun passwordAccount(
        connectivity: Connectivity,
        authentication: PasswordAuthentication,
        clearFirst: ClearBeforeSignIn,
    ): PasswordAccount = PasswordAccount(connectivity, authentication, clearFirst, SystemClock::elapsedRealtime)

    @Provides
    fun googleSignIn(
        connectivity: Connectivity,
        credentials: GoogleCredentials,
        authentication: Authentication,
        clearFirst: ClearBeforeSignIn,
    ): GoogleSignIn = GoogleSignIn(connectivity, credentials, authentication, clearFirst)

    /**
     * Steps 2 to 5 run in the application scope: signing out ends the screen that asked (M1-14). One for the app, so
     * that a new screen sees the sign-out that still runs (M2-381.2).
     */
    @Provides
    @Singleton
    fun signOut(
        connectivity: Connectivity,
        userData: LocalUserData,
        authentication: Authentication,
        credentials: GoogleCredentials,
        @ApplicationScope scope: CoroutineScope,
    ): SignOut = SignOut(connectivity, userData, authentication, credentials, scope)

    /**
     * One per process, in the application scope: MainActivity starts it once its start-up root is ready, and only
     * the first start watches (M1-89). Whatever comes to use Firestore without
     * MainActivity (a worker, say) starts it too.
     */
    @Provides
    @Singleton
    fun signedOutCleanup(
        session: SessionState,
        userData: LocalUserData,
        @ApplicationScope scope: CoroutineScope,
        ends: SessionEnds,
    ): SignedOutCleanup = SignedOutCleanup(session, userData, scope, ends)

    /** M2-374: the cleanup notes how a session ended, for the sign-in screen. */
    @Provides
    fun sessionEnds(
        marks: SessionMarks,
        queued: QueuedRecord,
    ): SessionEnds = SessionEnds(marks.note, { marks.deletion.uid() != null }, queued::unanswered)

    /** #405: every sign-in clears first after a signed-out clear failed; the cleanup remembers that it failed. */
    @Provides
    fun clearBeforeSignIn(cleanup: SignedOutCleanup): ClearBeforeSignIn = cleanup
}

/** A module of its own: the instrumented tests replace it, as two DataStores on one file fail (M2-374). */
@Module
@InstallIn(SingletonComponent::class)
object SessionNoteModule {
    @Provides
    @Singleton
    fun sessionNoteStore(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): SessionNoteStore =
        DataStoreSessionNoteStore(
            lastOpenedDataStore(CoroutineScope(dispatchers.io + SupervisorJob())) {
                context.preferencesDataStoreFile("session_note")
            },
        )
}
