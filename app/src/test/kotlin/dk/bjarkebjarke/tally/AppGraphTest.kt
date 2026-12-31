package dk.bjarkebjarke.tally

import android.os.SystemClock
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.internal.GeneratedComponentManager
import dagger.hilt.internal.GeneratedComponentManagerHolder
import dk.bjarkebjarke.tally.account.PreferencesCrashReports
import dk.bjarkebjarke.tally.account.PreferencesDeletionMarker
import dk.bjarkebjarke.tally.connectivity.AndroidConnectivity
import dk.bjarkebjarke.tally.data.account.FirebaseAccountDeletion
import dk.bjarkebjarke.tally.data.account.FirestoreAccountLists
import dk.bjarkebjarke.tally.data.account.FirestoreNameState
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholdDetails
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholdStart
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholds
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.session.CredentialManagerGoogleCredentials
import dk.bjarkebjarke.tally.data.session.FirebaseAuthentication
import dk.bjarkebjarke.tally.data.session.FirebasePasswordAuthentication
import dk.bjarkebjarke.tally.data.session.FirestoreEmulator
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.PendingSecondFactor
import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.CrashReports
import dk.bjarkebjarke.tally.domain.account.CrashReportsLocalUserData
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.account.DeletionMarkerLocalUserData
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdLocalUserData
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.LastOpenedLocalUserData
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SessionEnds
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteLocalUserData
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.household.HouseholdViewModel
import dk.bjarkebjarke.tally.household.PreferencesHouseholdNameStore
import dk.bjarkebjarke.tally.household.RefusalCheckedDetails
import dk.bjarkebjarke.tally.list.DataStoreDeletedEntries
import dk.bjarkebjarke.tally.list.DataStoreLastOpenedStore
import dk.bjarkebjarke.tally.list.DataStoreQueuedChangeStore
import dk.bjarkebjarke.tally.openlist.OpenListAsks
import dk.bjarkebjarke.tally.session.SessionModule
import dk.bjarkebjarke.tally.session.StartedActivity
import dk.bjarkebjarke.tally.start.LaterGates
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import dk.bjarkebjarke.tally.trace.SectionTracer
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.Optional
import javax.inject.Inject
import javax.inject.Provider
import kotlin.coroutines.ContinuationInterceptor

// trace: M2-153
// trace: M2-374 AUTH-02.2

/** M1-30: the app is a Hilt app, its activity is an entry point, and the graph binds the app's own implementations. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class AppGraphTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val firebase = FirebaseRule()

    @Inject
    lateinit var connectivity: Connectivity

    @Inject
    lateinit var session: SessionState

    @Inject
    lateinit var update: UpdateGate

    @Inject
    lateinit var email: EmailVerification

    @Inject
    lateinit var name: NameState

    @Inject
    lateinit var notices: HouseholdNotices

    @Inject
    lateinit var profiles: ProfileRepository

    @Inject
    lateinit var noticesProvider: Provider<HouseholdNotices>

    @Inject
    lateinit var nameStore: HouseholdNameStore

    @Inject
    lateinit var nameStores: Provider<HouseholdNameStore>

    @Inject
    lateinit var households: Households

    @Inject
    lateinit var householdDetails: HouseholdDetails

    @Inject
    lateinit var currentMembership: CurrentMembership

    @Inject
    lateinit var authentication: Authentication

    @Inject
    lateinit var passwordAuthentication: PasswordAuthentication

    @Inject
    lateinit var passwordAccounts: Provider<PasswordAccount>

    @Inject
    lateinit var userData: LocalUserData

    @Inject
    lateinit var sessionEnds: SessionEnds

    @Inject
    lateinit var lastOpenedStore: LastOpenedStore

    @Inject
    lateinit var lostAfterRestart: LostAfterRestart

    @Inject
    lateinit var openListAsks: OpenListAsks

    @Inject
    lateinit var itemsProvider: Provider<Items>

    @Inject
    lateinit var listsProvider: Provider<Lists>

    @Inject
    lateinit var firestoreSession: FirestoreSession

    @Inject
    lateinit var deletedEntries: DeletedEntriesStore

    @Inject
    lateinit var credentials: GoogleCredentials

    @Inject
    lateinit var googleSignIn: GoogleSignIn

    @Inject
    lateinit var signOut: SignOut

    @Inject
    lateinit var accountDeletion: AccountDeletion

    @Inject
    lateinit var deleteAccount: DeleteAccount

    @Inject
    lateinit var startedActivity: StartedActivity

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    @Inject
    lateinit var minVersionStore: MinVersionStore

    @Inject
    lateinit var rechecks: UpdateRechecks

    @Inject
    lateinit var rechecksAgain: Provider<UpdateRechecks>

    @Inject
    lateinit var firebaseEndpoints: Set<@JvmSuppressWildcards FirebaseEndpoints>

    @Inject
    lateinit var firestoreEmulator: Optional<FirestoreEmulator>

    @Inject
    lateinit var sectionTracer: SectionTracer

    @Inject
    lateinit var laterGates: LaterGates

    @Inject
    lateinit var householdStart: HouseholdStart

    /** M2-42: only the benchmark build (src/benchmark) moves Firebase to the emulator suite; this graph does not. */
    @Test
    fun firebaseKeepsItsOwnEndpoints() {
        hilt.inject()
        firebaseEndpoints.shouldBeEmpty()
        firestoreEmulator.isPresent shouldBe false
        hostOfANewInstance(firestoreSession) shouldBe "firestore.googleapis.com"
    }

    /** M2-42 (R1-01, R2-01 of PR 757): on the benchmark build's emulator, every instance the session makes. */
    @Test
    fun aSessionOnAnEmulatorConnectsEachNewInstanceThere() {
        hilt.inject()
        val session =
            SessionModule.firestoreSession(
                Optional.of(FirestoreEmulator("10.0.2.2", 8080)),
                CoroutineScope(SupervisorJob()),
                QueuedRecord(FakeQueuedChangeStore(), CoroutineScope(SupervisorJob())),
                RuntimeEnvironment.getApplication(),
                deletedEntries,
            )
        // The second is a new instance after the first ended, as after a sign-out's clear.
        repeat(2) { hostOfANewInstance(session) shouldBe "10.0.2.2:8080" }
    }

    // trace: M2-372 SYNC-01.5
    // Before each change the session reads what the app may still use, not all that is free.
    @Test
    fun theSessionReadsTheSpaceTheAppMayStillUse() {
        hilt.inject()
        val data = RuntimeEnvironment.getApplication().dataDir.path
        val free = field<() -> Long>(firestoreSession, "freeSpace")
        listOf(0, 3, 256).forEach { blocks ->
            ShadowStatFs.registerStats(data, 1_000, 500, blocks)
            free() shouldBe blocks * ShadowStatFs.BLOCK_SIZE.toLong()
        }
    }

    // trace: M3-12.1.2 ITEM-06.10
    // The day's count outlives the process: the one session has it over the one file on the phone.
    @Test
    fun theSessionCountsTheDaysDeletedEntriesOnThePhone() {
        hilt.inject()
        val budget = field<HistoryBudget>(firestoreSession, "historyBudget")
        field<DeletedEntriesStore>(budget, "store") shouldBeSameInstanceAs deletedEntries
        deletedEntries.shouldBeInstanceOf<DataStoreDeletedEntries>()
    }

    /** Where an instance from [session]'s factory connects (by name: no Firestore here); then ended, by a clear. */
    private fun hostOfANewInstance(session: FirestoreSession): String {
        val instance = field<() -> Any>(session, "newInstance")()

        fun Any.call(name: String): Any = checkNotNull(javaClass.getMethod(name).invoke(this))
        return (instance.call("getFirestoreSettings").call("getHost") as String).also { closeFirestore(session) }
    }

    /** M2-153: the graph's tracer is the system trace, for the gates and Delete account's household step. */
    @Test
    fun theSectionsGoToTheSystemTrace() {
        hilt.inject()
        sectionTracer shouldBeSameInstanceAs AndroidSectionTracer
        laterGates.sections shouldBeSameInstanceAs AndroidSectionTracer
        field<SectionTracer>(householdStart, "tracer") shouldBeSameInstanceAs AndroidSectionTracer
    }

    /** M1-62: with no minimum read, the update gate passes (the name gate is Firestore's since M1-39.2, below). */
    @Test
    fun theUpdateGatePassesWithNoMinimumRead() {
        hilt.inject()
        runBlocking { update.updateRequired().first() shouldBe false }
    }

    /**
     * M1-39.1: create account's saveName step writes `users/{uid}.name` over Firestore, on the app's one
     * [FirestoreSession] and the same Auth session as the sign-in, in place of the stand-in that saved nothing.
     */
    @Test
    fun theNameIsSavedOverFirestoreOnTheAppSession() {
        hilt.inject()
        profiles.shouldBeInstanceOf<FirestoreProfileRepository>()
        field<FirestoreSession>(profiles, "session") shouldBeSameInstanceAs firestoreSession
        field<Any>(profiles, "auth") shouldBeSameInstanceAs field<Any>(session, "auth")
    }

    /**
     * M1-39.2: the name gate follows `users/{uid}.name` over Firestore (M1-39.1's state), on the app's one
     * [FirestoreSession] and the sign-in's Auth session, in place of the stand-in that counted every name as saved.
     */
    @Test
    fun theNameGateFollowsTheUsersDocOnTheAppSession() {
        hilt.inject()
        name.shouldBeInstanceOf<FirestoreNameState>()
        field<FirestoreSession>(name, "session") shouldBeSameInstanceAs firestoreSession
        field<Any>(name, "auth") shouldBeSameInstanceAs field<Any>(session, "auth")
    }

    // trace: M2-31

    /** M2-31 (review of #842): FirestoreItems keeps per-instance state (M2-20.2), so there is one per process. */
    @Test
    fun theItemsAreOneFirestoreInstancePerProcess() {
        hilt.inject()
        itemsProvider.get().shouldBeInstanceOf<FirestoreItems>()
        itemsProvider.get() shouldBeSameInstanceAs itemsProvider.get()
        listsProvider.get() shouldBeSameInstanceAs listsProvider.get() // ListCommits' state (M2-128.2)
    }

    /**
     * M1-186: the notices are the self-heal's over Firestore and the app-private name copy, in place of the M1-62
     * stand-in, one per process, so a notice survives the start screen's re-collection; signed out, there is none.
     */
    @Test
    fun theNoticesAreOneSelfHealOverFirestoreAndTheNameCopy() {
        hilt.inject()
        notices.shouldBeInstanceOf<SelfHealNotices>()
        notices shouldBeSameInstanceAs noticesProvider.get()
        nameStore.shouldBeInstanceOf<PreferencesHouseholdNameStore>()
        nameStore shouldBeSameInstanceAs nameStores.get()
        val start = field<HouseholdStart>(notices, "start")
        start.shouldBeInstanceOf<FirestoreHouseholdStart>()
        field<FirestoreSession>(start, "session") shouldBeSameInstanceAs firestoreSession
        field<Any>(start, "auth") shouldBeSameInstanceAs field<Any>(session, "auth")
        field<HouseholdNameStore>(start, "names") shouldBeSameInstanceAs nameStore
        field<SectionTracer>(start, "tracer") shouldBeSameInstanceAs AndroidSectionTracer
        field<HouseholdNameStore>(notices, "names") shouldBeSameInstanceAs nameStore
        runBlocking { (notices as SelfHealNotices).startCheck() shouldBe null }
    }

    /**
     * M1-19.3: the household screen's sources are Firestore's on the app's one [FirestoreSession], the reads and the
     * writes saving the one household-name copy, and its view model is a Hilt view model.
     */
    @Test
    fun theHouseholdScreenReadsAndWritesThroughFirestoreAndTheNameCopy() {
        hilt.inject()
        households.shouldBeInstanceOf<FirestoreHouseholds>()
        // M2-117: the reads the screens get ask the app's one self-heal when a household read is refused.
        householdDetails.shouldBeInstanceOf<RefusalCheckedDetails>()
        field<HouseholdNotices>(householdDetails, "notices") shouldBeSameInstanceAs notices
        val serverDetails = field<HouseholdDetails>(householdDetails, "details")
        serverDetails.shouldBeInstanceOf<FirestoreHouseholdDetails>()
        currentMembership.shouldBeInstanceOf<FirestoreCurrentMembership>()
        field<FirestoreSession>(households, "session") shouldBeSameInstanceAs firestoreSession
        field<FirestoreSession>(serverDetails, "session") shouldBeSameInstanceAs firestoreSession
        field<FirestoreSession>(currentMembership, "session") shouldBeSameInstanceAs firestoreSession
        field<HouseholdNameStore>(households, "names") shouldBeSameInstanceAs nameStore
        field<HouseholdNameStore>(serverDetails, "names") shouldBeSameInstanceAs nameStore
        // @HiltViewModel has class retention: its generated multibinding module is the proof Hilt knows the view model
        Class.forName(HouseholdViewModel::class.java.name + "_HiltModules").shouldNotBeNull()
    }

    /**
     * M1-129: the email-verified gate is Firebase's, on the same Auth session as the password calls, so Continue's new
     * ID token (reloadEmailVerified) is the one the gate reads. The GateModule stand-in passed every account.
     */
    @Test
    fun theEmailGateIsFirebasesOnThePasswordSession() {
        hilt.inject()
        email.shouldBeInstanceOf<FirebasePasswordAuthentication>()
        passwordAuthentication shouldBeSameInstanceAs email
    }

    /**
     * M1-121: the password calls are Firebase's, and the app has one [PasswordAccount] with the phone's monotonic
     * clock, so the Send again limits span the sign-up and the "check your email" screens.
     */
    @Test
    fun thePasswordCallsAreFirebasesWithOnePasswordAccount() {
        hilt.inject()
        passwordAuthentication.shouldBeInstanceOf<FirebasePasswordAuthentication>()
        val passwordAccount = passwordAccounts.get()
        passwordAccount shouldBeSameInstanceAs passwordAccounts.get()
        val clock =
            PasswordAccount::class.java
                .getDeclaredField("nowMs")
                .apply { isAccessible = true }
                .get(passwordAccount) as Function0<*>
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
        clock() shouldBe SystemClock.elapsedRealtime()
    }

    @Test
    fun connectivityIsTheAndroidImplementation() {
        hilt.inject()
        connectivity.shouldBeInstanceOf<AndroidConnectivity>()
    }

    /**
     * M1-88: one Firebase Auth session is both the session state the start routes on and the sign-in, and one Firestore
     * holder is both the copy sign-out deletes and every repository's Firestore (M1-67). Separate instances would
     * route on a session the sign-in never changes, or delete a copy no repository writes to. M1-186: the copy
     * sign-out deletes also holds the household-name copy the household reads save, and the self-heal's notice.
     */
    @Test
    fun oneFirebaseSessionIsTheStateTheSignInAndTheLocalCopy() {
        hilt.inject()
        session.shouldBeInstanceOf<FirebaseAuthentication>()
        authentication shouldBeSameInstanceAs session
        userData.shouldBeInstanceOf<DeletionMarkerLocalUserData>()
        val noted = field<LocalUserData>(userData, "userData").shouldBeInstanceOf<SessionNoteLocalUserData>()
        // M2-374: the note the sign-out closes is the one the cleanup and the sign-in screen read
        field<SessionNoteStore>(sessionEnds, "store") shouldBeSameInstanceAs field<SessionNoteStore>(noted, "store")
        val crash = field<LocalUserData>(noted, "userData").shouldBeInstanceOf<CrashReportsLocalUserData>()
        field<CrashReports>(crash, "crashReports").shouldBeInstanceOf<PreferencesCrashReports>()
        val lastOpened = field<LocalUserData>(crash, "userData").shouldBeInstanceOf<LastOpenedLocalUserData>()
        field<LastOpenedStore>(lastOpened, "store").shouldBeInstanceOf<DataStoreLastOpenedStore>()
        field<LastOpenedStore>(lastOpened, "store") shouldBeSameInstanceAs lastOpenedStore
        val household = field<LocalUserData>(lastOpened, "userData").shouldBeInstanceOf<HouseholdLocalUserData>()
        field<LocalUserData>(household, "firestore") shouldBeSameInstanceAs firestoreSession
        field<SelfHealNotices>(household, "notices") shouldBeSameInstanceAs notices
        // M2-213: the record its clear deletes is the one the start checks, and the home shows what that check found
        openListAsks.lost shouldBeSameInstanceAs lostAfterRestart
        val record = field<QueuedRecord>(firestoreSession, "queued")
        field<QueuedRecord>(lostAfterRestart, "record") shouldBeSameInstanceAs record
        field<QueuedChangeStore>(record, "store").shouldBeInstanceOf<DataStoreQueuedChangeStore>()
    }

    /**
     * M1-27.1 R1-01: one min-version store (one DataStore on its file) behind every gate; a second one would crash.
     * M2-79.2: the gate is the min-version gate rechecked by UpdateRechecks.
     */
    @Test
    fun theUpdateGateUsesTheOneMinVersionStore() {
        hilt.inject()
        field<MinVersionStore>(field<UpdateGate>(update, "gate"), "store") shouldBeSameInstanceAs minVersionStore
    }

    /**
     * M2-79.2 R1-03: the open list asks the one UpdateRechecks the update gate is rechecked through; with two
     * instances an ask would go to a gate nobody collects.
     */
    @Test
    fun theOpenListAndTheUpdateGateShareTheOneUpdateRechecks() {
        hilt.inject()
        rechecksAgain.get() shouldBeSameInstanceAs rechecks
        field<UpdateRechecks>(update, "this\$0") shouldBeSameInstanceAs rechecks
    }

    /** M1-32.3, M2-24: Delete account is built from the app's Firebase classes, over its one session and picker. */
    @Test
    fun deleteAccountIsBuiltFromTheAppsFirebaseClasses() {
        hilt.inject()
        accountDeletion.shouldBeInstanceOf<FirebaseAccountDeletion>()
        field<FirestoreSession>(accountDeletion, "session") shouldBeSameInstanceAs firestoreSession
        // M2-24: the list calls of AUTH-04 on the same session and Auth.
        val lists = field<FirestoreAccountLists>(accountDeletion, "lists")
        field<FirestoreSession>(lists, "session") shouldBeSameInstanceAs firestoreSession
        field<Any>(lists, "auth") shouldBeSameInstanceAs field<Any>(accountDeletion, "auth")
        field<HouseholdStart>(deleteAccount, "start").shouldBeInstanceOf<FirestoreHouseholdStart>()
        field<Households>(deleteAccount, "households").shouldBeInstanceOf<FirestoreHouseholds>()
        field<AccountDeletion>(deleteAccount, "deletion").shouldBeInstanceOf<FirebaseAccountDeletion>()
        val reauthentication = field<Reauthentication>(deleteAccount, "reauthentication")
        field<PasswordAuthentication>(
            reauthentication,
            "passwords",
        ).shouldBeInstanceOf<FirebasePasswordAuthentication>()
        field<GoogleCredentials>(reauthentication, "credentials") shouldBeSameInstanceAs credentials
        field<AccountDeletion>(reauthentication, "deletion").shouldBeInstanceOf<FirebaseAccountDeletion>()
    }

    /** M2-134: a code finishes whatever waits, so every place that signs in shares the one waiting place. */
    @Test
    fun everyPlaceThatSignsInSharesTheOneWaitingSecondFactor() {
        hilt.inject()
        val pending = field<PendingSecondFactor>(authentication, "pending")
        field<PendingSecondFactor>(passwordAuthentication, "pending") shouldBeSameInstanceAs pending
        field<PendingSecondFactor>(accountDeletion, "pending") shouldBeSameInstanceAs pending
    }

    /** M1-32.4: the deletion saves the marker in app-private preferences, and the sign-out's clear deletes that one. */
    @Test
    fun theDeletionAndTheSignOutShareOneMarker() {
        hilt.inject()
        val marker = field<DeletionMarker>(deleteAccount, "marker").shouldBeInstanceOf<PreferencesDeletionMarker>()
        field<DeletionMarker>(userData, "marker") shouldBeSameInstanceAs marker
        // M2-374: the end of a session is not told of while that marker says that the account is deleted here
        runBlocking {
            sessionEnds.opened()
            marker.save("me")
            sessionEnds.ended()
            sessionEnds.told().first() shouldBe null
            marker.delete()
            sessionEnds.ended()
            sessionEnds.told().first() shouldBe SessionNote.Ended
        }
    }

    /** M1-88: the graph builds [googleSignIn] and [signOut] too; SignInAndSignOutWiringTest checks what they use. */
    @Test
    fun theCredentialsComeFromCredentialManager() {
        hilt.inject()
        credentials.shouldBeInstanceOf<CredentialManagerGoogleCredentials>()
    }

    /**
     * M1-88 (R1-02, S1-02): the picker opens in the activity MainActivity reports (SignedOutStartTest checks that part)
     * and asks for the configured web client. Another activity source or an empty id would answer Failed to every
     * Google sign-in.
     */
    @Test
    fun theCredentialsAskInTheStartedActivityForTheConfiguredWebClient() {
        hilt.inject()

        fun field(name: String) =
            CredentialManagerGoogleCredentials::class.java
                .getDeclaredField(name)
                .apply { isAccessible = true }
                .get(credentials)
        field("foreground") shouldBeSameInstanceAs startedActivity
        field("webClientId") shouldBe
            CredentialManagerGoogleCredentials.webClientId(RuntimeEnvironment.getApplication())
    }

    /** A constructor argument kept as [name], to check the wiring; renaming the field means renaming it here. */
    private inline fun <reified T> field(
        owner: Any,
        name: String,
    ): T =
        owner.javaClass
            .getDeclaredField(name)
            .apply { isAccessible = true }
            .get(owner) as T

    /**
     * Sign-out's steps 2 to 5 run in the application scope, with a SupervisorJob (checklist section 5): one failed
     * sign-out ends nothing, so the next one still runs.
     */
    @Test
    fun theApplicationScopeOutlivesAFailedChild() {
        hilt.inject()
        val failed = scope.async { error("a failed sign-out step") }
        runBlocking { failed.join() }
        scope.isActive shouldBe true
    }

    /**
     * M1-202: the application scope runs on Default, and the preference files are read and written on IO, as before
     * the dispatchers were injected (detekt InjectDispatcher). By name, so this test names no dispatcher itself.
     */
    @Test
    fun theScopeRunsOnDefaultAndThePreferenceFilesOnIo() {
        hilt.inject()
        scope.coroutineContext[ContinuationInterceptor].toString() shouldBe "Dispatchers.Default"
        field<CoroutineDispatcher>(nameStore, "io").toString() shouldBe "Dispatchers.IO"
        field<CoroutineDispatcher>(minVersionStore, "io").toString() shouldBe "Dispatchers.IO"
        val marker = field<DeletionMarker>(deleteAccount, "marker")
        field<CoroutineDispatcher>(marker, "io").toString() shouldBe "Dispatchers.IO"
    }
}

/** Without the test application: the manifest's application and MainActivity are the app's own Hilt entry points. */
@RunWith(RobolectricTestRunner::class)
class TallyApplicationTest {
    @Test
    fun manifestApplicationAndMainActivityAreHiltEntryPoints() {
        val app = RuntimeEnvironment.getApplication()
        app.shouldBeInstanceOf<TallyApplication>()
        app.shouldBeInstanceOf<GeneratedComponentManager<*>>()
        GeneratedComponentManagerHolder::class.java.isAssignableFrom(MainActivity::class.java).shouldBeTrue()
    }
}
