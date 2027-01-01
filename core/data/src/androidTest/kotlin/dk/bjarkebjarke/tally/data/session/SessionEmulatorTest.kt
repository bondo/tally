package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.CrashReports
import dk.bjarkebjarke.tally.domain.account.CrashReportsLocalUserData
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.SessionEnds
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteLocalUserData
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import dk.bjarkebjarke.tally.domain.session.SignOutTiming
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeSessionNoteStore
import dk.bjarkebjarke.tally.testing.android.AuthDropReport
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.endAndAwait
import dk.bjarkebjarke.tally.testing.sessionEnds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M1-67 AUTH-01.3 AUTH-03.1 AUTH-03.2
// trace: M1-89 AUTH-03.5
// trace: M2-132
// trace: M2-374.1 AUTH-02.2 AUTH-02.3
// trace: M2-374.3
// trace: M2-411 SYNC-01.4

/**
 * M1-67 against the Auth and Firestore emulators (`ui` job): Google sign-in with a Google-style credential, the session
 * state, and the M1-14 sign-out (OQ-13) over the real Firestore cache and write queue; M1-89: the copy goes when
 * Firebase ends a session by itself. `runBlocking`, not `runTest`: the emulators answer in real time, and virtual time
 * would end the sign-out wait before they do. M2-132: the "Send crash reports" choice goes with the copy.
 */
@RunWith(AndroidJUnit4::class)
class SessionEmulatorTest {
    private lateinit var app: FirebaseApp
    private lateinit var auth: FirebaseAuth
    private lateinit var authentication: FirebaseAuthentication
    private lateinit var userData: FirestoreSession
    private val sessions = TestSessions()
    private val credentials = FakeCredentialState()
    private val externalScope = CoroutineScope(SupervisorJob())
    private var rulesReplaced = false

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        auth = FirebaseAuth.getInstance(app)
        auth.signOut() // Firebase restores a user an earlier run left signed in
        authentication = FirebaseAuthentication(auth)
        userData = sessions.session(app)
        // The documents below are outside the project's rules: these tests are about the copy on the phone.
        rulesReplaced = true
        FirebaseEmulator.loadAllowAllRules()
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) {
            // Whatever a test left (or the code under test failed to clear): a new Firestore instance with the network
            // on and an empty cache, and no session.
            emulatorTest {
                externalScope.endAndAwait() // a clear runs on after a cancel, on the same files (#1466)
                sessions.retire()
                val firestore = FirebaseEmulator.firestore(app)
                firestore.terminate().await()
                firestore.clearPersistence().await()
                auth.signOut()
            }
        }
        if (rulesReplaced) FirebaseEmulator.restoreProjectRules()
    }

    @Test
    fun aGoogleCredentialSignsInWithAVerifiedEmail() =
        emulatorTest {
            val email = "google-${UUID.randomUUID()}@example.com"

            assertEquals(GoogleSignInResult.SignedIn, authentication.signInWithGoogle(googleIdToken(email)))

            val user = checkNotNull(auth.currentUser)
            assertEquals(email, user.email)
            val token = user.getIdToken(false).await()
            assertEquals(GoogleAuthProvider.PROVIDER_ID, token.signInProvider)
            assertEquals(true, token.claims["email_verified"])
        }

    @Test
    fun aRefusedOrEmptyTokenSignsNobodyIn() =
        emulatorTest {
            assertEquals(GoogleSignInResult.Failed, authentication.signInWithGoogle("not-a-google-id-token"))
            // Firebase's credential throws on an empty token; Authentication throws nothing.
            assertEquals(GoogleSignInResult.Failed, authentication.signInWithGoogle(""))

            assertNull(auth.currentUser)
            assertFalse(authentication.signedIn().first())
        }

    @Test
    fun theSessionStateFollowsSignInAndSignOut() =
        emulatorTest {
            val states = Channel<Boolean>(Channel.UNLIMITED)
            val collecting = launch { authentication.signedIn().collect { states.send(it) } }

            assertFalse(states.receive())
            signIn(googleIdToken("state-${UUID.randomUUID()}@example.com"))
            assertTrue(states.receive())
            authentication.signOut()
            assertFalse(states.receive())
            collecting.cancel()
        }

    // trace: M2-180.5
    // trace: M2-180.7
    @Test
    fun aRunningCollectorSeesFirebaseEndTheSessionAndTheNextSignIn() =
        emulatorTest {
            val states = Channel<Boolean>(Channel.UNLIMITED)
            val collecting = launch { authentication.signedIn().collect { states.send(it) } }
            assertFalse(states.receive())
            signIn(googleIdToken("ended-${UUID.randomUUID()}@example.com"))
            assertTrue(states.receive())
            val user = checkNotNull(auth.currentUser)

            AuthEmulator.disableUser(user.uid)
            try {
                user.getIdToken(true).await()
            } catch (expected: FirebaseAuthInvalidUserException) {
                // The refusal that makes Firebase sign out.
            }

            assertFalse(states.receive())
            signIn(googleIdToken("next-${UUID.randomUUID()}@example.com"))
            assertTrue(states.receive())
            collecting.cancel()
        }

    // M2-411: the waits on the real write queue say when a change has grown old, and when it is sent; a second
    // collector gets the age the first one saw, not a count of its own.
    @Test
    fun aChangeKeptFromTheServerTurnsOverdueAndIsNoLongerOnceItIsSent() =
        emulatorTest {
            signIn(googleIdToken("overdue-${UUID.randomUUID()}@example.com"))
            val firestore = userData.firestore()
            firestore.disableNetwork().await()
            val write = firestore.document("overdue/${UUID.randomUUID()}").set(mapOf("sent" to false))
            userData.unsent.report("test", true)

            assertTrue(userData.overdue.first { it })
            assertTrue(userData.overdue.first())

            firestore.enableNetwork().await()
            write.await()
            // The flag is still up: it is the wait for the write that has answered, not the flag, that ends it.
            assertFalse(userData.overdue.first { !it })
            userData.unsent.report("test", false)
        }

    @Test
    fun signOutWithEverythingSentAsksNothingAndKeepsTheServerCopy() =
        emulatorTest {
            signIn(googleIdToken("sent-${UUID.randomUUID()}@example.com"))
            val path = "sign-out/${UUID.randomUUID()}"
            userData
                .firestore()
                .document(path)
                .set(mapOf("sent" to true))
                .await()
            assertTrue(cacheHas(path))

            assertEquals(SignOutResult.SignedOut, signOut()())

            assertNull(auth.currentUser)
            assertEquals(1, credentials.cleared)
            // The copy on the phone is gone (read before the server read caches it again); the server keeps it.
            assertFalse(cacheHas(path))
            assertTrue(serverHas(path))
        }

    // M2-35.1 R1-01: the write a gone listener saw pending ends as unsent once Firestore sends it (the offline bar).
    @Test
    fun aWriteAGoneListenerSawPendingCountsAsUnsentUntilFirestoreSendsIt() =
        emulatorTest {
            signIn(googleIdToken("detached-${UUID.randomUUID()}@example.com"))
            val firestore = userData.firestore()
            firestore.disableNetwork().await()
            firestore.document("sign-out/${UUID.randomUUID()}").set(mapOf("sent" to false)) // queued, not awaited
            userData.unsent.report("open.l.items", true)
            userData.detachUnsent("open.l.items")
            assertTrue(userData.unsentChangesSeen())
            firestore.enableNetwork().await()
            while (userData.unsentChangesSeen()) delay(POLL_MS)
        }

    @Test
    fun signOutAnywayDropsAWriteNoListenerSawThenEndsTheSession() =
        emulatorTest {
            val token = googleIdToken("unsent-${UUID.randomUUID()}@example.com")
            signIn(token)
            val before = userData.firestore()
            assertSame(before, userData.firestore())
            before.disableNetwork().await()
            val path = "sign-out/${UUID.randomUUID()}"
            // Queued and never sent: the network is off, and no listener is open on it.
            before.document(path).set(mapOf("sent" to false))
            val signOut = signOut()

            assertEquals(SignOutResult.ConfirmUnsentChanges(unsentChangesSeen = false), signOut())
            assertNotNull(auth.currentUser)
            assertEquals(SignOutResult.SignedOut, signOut.discardingUnsentChanges())
            assertNull(auth.currentUser)
            assertEquals(1, credentials.cleared)

            // The same user on a new instance, network on: a write queue that survived the sign-out is sent now.
            signIn(token)
            val after = userData.firestore()
            assertNotSame(before, after)
            after.waitForPendingWrites().await()
            assertFalse(serverHas(path))
        }

    @Test
    fun aWaitThatAUserChangeEndsIsAFailedWait() =
        emulatorTest {
            signIn(googleIdToken("change-${UUID.randomUUID()}@example.com"))
            val firestore = userData.firestore()
            firestore.disableNetwork().await()
            firestore.document("sign-out/${UUID.randomUUID()}").set(mapOf("sent" to false))
            // UNDISPATCHED: the wait is registered with Firestore before the user changes.
            val wait = async(start = CoroutineStart.UNDISPATCHED) { userData.awaitPendingWrites() }

            auth.signOut()

            assertFalse(wait.await())
        }

    @Test
    fun aWaitWhileASignOutClearsIsAFailedWait() =
        emulatorTest {
            // UNDISPATCHED: when async returns, clear() has terminated the instance and waits for Firestore.
            val clearing = async(start = CoroutineStart.UNDISPATCHED) { userData.clear() }

            // A second "Sign out" while the first still clears (its screen went away): ask first, throw nothing.
            assertFalse(userData.awaitPendingWrites())
            assertTrue(clearing.await())
        }

    @Test
    fun aCancelledWaitPassesTheCancellationOn() =
        emulatorTest {
            val firestore = userData.firestore()
            firestore.disableNetwork().await()
            firestore.document("sign-out/${UUID.randomUUID()}").set(mapOf("sent" to false))
            var answer: Boolean? = null
            // UNDISPATCHED: the wait is registered with Firestore before its caller goes away.
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { answer = userData.awaitPendingWrites() }

            waiting.cancelAndJoin()

            // LocalUserData throws CancellationException and nothing else: a cancelled caller gets no answer.
            assertNull(answer)
        }

    @Test
    fun aClearWhoseCallerIsCancelledStillDeletesTheCopy() =
        emulatorTest {
            val path = "sign-out/${UUID.randomUUID()}"
            userData
                .firestore()
                .document(path)
                .set(mapOf("sent" to true))
                .await()
            assertTrue(cacheHas(path))

            launch {
                cancel() // the caller is gone before clear() starts
                userData.clear()
            }.join()

            assertFalse(cacheHas(path))
        }

    @Test
    fun aCopyThatCannotBeDeletedFailsTheSignOutAndKeepsTheSession() =
        emulatorTest {
            signIn(googleIdToken("stuck-${UUID.randomUUID()}@example.com"))
            val before = userData.firestore()
            before
                .document("sign-out/${UUID.randomUUID()}")
                .set(mapOf("sent" to true))
                .await()
            // The first half of a clear, then a databases directory the app cannot write: clearPersistence fails.
            before.terminate().await()
            val databases = checkNotNull(app.applicationContext.getDatabasePath("firestore").parentFile)
            assertTrue(databases.setWritable(false, false))
            val result =
                try {
                    signOut().discardingUnsentChanges()
                } finally {
                    databases.setWritable(true) // owner only: the app, its owner, is the only one that writes there
                }

            assertEquals(SignOutResult.Failed, result)
            assertNotNull(auth.currentUser)
            assertEquals(0, credentials.cleared)
            assertNotSame(before, userData.firestore())
        }

    /**
     * M1-89 (#357): Firebase signs out by itself when a token refresh is refused, here because the account was
     * disabled, and the signed-out cleanup then deletes the copy on the phone. Disabled, not deleted: firebase-auth
     * 25.0.0 signs out on USER_DISABLED, USER_NOT_FOUND (Firebase's answer for a deleted account) and TOKEN_EXPIRED (a
     * changed password), but the emulator answers a deleted account's refresh with INVALID_REFRESH_TOKEN.
     */
    @Test
    fun aSessionFirebaseEndsByItselfLeavesNoCopyOnThePhone() =
        emulatorTest {
            signIn(googleIdToken("disabled-${UUID.randomUUID()}@example.com"))
            val user = checkNotNull(auth.currentUser)
            val path = "sign-out/${UUID.randomUUID()}"
            userData
                .firestore()
                .document(path)
                .set(mapOf("sent" to true))
                .await()
            assertTrue(cacheHas(path))
            val watched = ReportedClears(userData)
            SignedOutCleanup(authentication, watched, externalScope, sessionEnds()).start()

            AuthEmulator.disableUser(user.uid)
            val refused =
                try {
                    user.getIdToken(true).await()
                    null
                } catch (expected: FirebaseAuthInvalidUserException) {
                    expected
                }

            assertEquals("ERROR_USER_DISABLED", refused?.errorCode)
            // Nothing here signed out: Firebase did, and the watcher cleared at that change.
            assertTrue(watched.answers.receive())
            assertNull(auth.currentUser)
            assertFalse(cacheHas(path))
        }

    /** M2-374: the watcher notes a session Firebase ends by itself, with a change unsent, but not a sign-out here. */
    @Test
    fun aSessionFirebaseEndsByItselfIsNotedAndASignOutIsNot() =
        emulatorTest {
            val notes = FakeSessionNoteStore()
            val queued = QueuedRecord(FakeQueuedChangeStore(), externalScope)
            userData = sessions.session(app, queued)
            val watched = ReportedClears(SessionNoteLocalUserData(userData, notes))
            val ends = SessionEnds(notes, { false }, queued::unanswered)
            SignedOutCleanup(authentication, watched, externalScope, ends).start()
            watched.answers.receive() // the signed-out start
            assertNull(notes.saved.value)

            signIn(googleIdToken("note-${UUID.randomUUID()}@example.com"))
            notes.saved.first { it == SessionNote.Open }
            queued.queued("list", null, Wanted())
            assertEquals(SignOutResult.SignedOut, signOut(watched).discardingUnsentChanges())
            repeat(2) { assertTrue(watched.answers.receive()) } // the sign-out's clear and the watcher's
            assertNull(notes.saved.value)

            signIn(googleIdToken("noted-${UUID.randomUUID()}@example.com"))
            notes.saved.first { it == SessionNote.Open }
            queued.queued("list", null, Wanted())
            val user = checkNotNull(auth.currentUser)
            AuthEmulator.disableUser(user.uid)
            try {
                user.getIdToken(true).await()
            } catch (expected: FirebaseAuthInvalidUserException) {
                // The refusal that makes Firebase sign out.
            }
            assertTrue(watched.answers.receive())
            assertEquals(SessionNote.EndedUnsentLost, notes.saved.value)
            assertFalse(queued.unanswered())
        }

    /** M2-132: a session Firebase ends by itself takes the crash-report choice with the copy; signed in, it stays. */
    @Test
    fun aSessionFirebaseEndsByItselfTurnsCrashReportsOff() =
        emulatorTest {
            signIn(googleIdToken("consent-${UUID.randomUUID()}@example.com"))
            val user = checkNotNull(auth.currentUser)
            val choice = CrashReportsChoice(on = true)
            val watched = ReportedClears(CrashReportsLocalUserData(userData, choice))
            SignedOutCleanup(authentication, watched, externalScope, sessionEnds()).start()
            assertTrue(choice.isSending())

            AuthEmulator.disableUser(user.uid)
            try {
                user.getIdToken(true).await()
            } catch (expected: FirebaseAuthInvalidUserException) {
                // The refusal that makes Firebase sign out.
            }

            assertTrue(watched.answers.receive())
            assertNull(auth.currentUser)
            assertFalse(choice.isSending())
        }

    @Test
    fun theAuthRecordKeepsTheGoogleNameEmailAndPhotoLink() =
        emulatorTest {
            // Privacy Q5 (docs/privacy section 2): what the Firebase Auth record keeps from a Google sign-in.
            val email = "record-${UUID.randomUUID()}@example.com"

            assertEquals(
                GoogleSignInResult.SignedIn,
                authentication.signInWithGoogle(googleIdToken(email, NAME, PHOTO)),
            )

            val user = checkNotNull(auth.currentUser)
            user.reload().await() // what the server keeps, not what the sign-in answered
            assertEquals(listOf(NAME, email, PHOTO), listOf(user.displayName, user.email, user.photoUrl?.toString()))
            val google = user.providerData.single { it.providerId == GoogleAuthProvider.PROVIDER_ID }
            assertEquals(
                listOf(googleAccountId(email), NAME, email, PHOTO),
                listOf(google.uid, google.displayName, google.email, google.photoUrl?.toString()),
            )
        }

    @Test
    fun theProfileIsTheSignedInNameAndEmailAndEmptyAfterSignOut() =
        emulatorTest {
            val email = "profile-${UUID.randomUUID()}@example.com"
            assertEquals(AccountProfile(null, null), authentication.current())

            authentication.signInWithGoogle(googleIdToken(email, NAME))
            assertEquals(AccountProfile(NAME, email), authentication.current())

            signOut().discardingUnsentChanges()
            assertEquals(AccountProfile(null, null), authentication.current())
        }

    @Test
    fun aBlankGoogleNameIsNoName() =
        emulatorTest {
            val email = "blank-${UUID.randomUUID()}@example.com"
            authentication.signInWithGoogle(googleIdToken(email, "  "))
            assertEquals(AccountProfile(null, email), authentication.current())
        }

    private suspend fun signIn(token: String) {
        auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
    }

    /** Firestore fails a cache read of a document its cache does not hold. */
    private suspend fun cacheHas(path: String) =
        try {
            userData
                .firestore()
                .document(path)
                .get(Source.CACHE)
                .await()
                .exists()
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    private suspend fun serverHas(path: String) =
        userData
            .firestore()
            .document(path)
            .get(Source.SERVER)
            .await()
            .exists()

    private fun signOut(userData: LocalUserData = this.userData) =
        SignOut(
            connectivity = { true },
            userData = userData,
            authentication = authentication,
            credentials = credentials,
            externalScope = externalScope,
            timing = SignOutTiming(PENDING_WRITES_TIMEOUT_MS),
        )

    /** The Auth emulator takes strict JSON claims as a fake Google ID token; `sub` is the Google account id. */
    private fun googleIdToken(
        email: String,
        name: String? = null,
        photo: String? = null,
    ) = JSONObject()
        .put("sub", googleAccountId(email))
        .put("email", email)
        .put("email_verified", true)
        .putOpt("name", name)
        .putOpt("picture", photo)
        .toString()

    private fun googleAccountId(email: String) = "google-$email"

    /** A hung emulator call fails its test instead of the whole `ui` job. */
    private fun emulatorTest(block: suspend CoroutineScope.() -> Unit) {
        AuthDropReport.SHARED.around { runBlocking { withTimeout(TEST_TIMEOUT_MS, block) } }
    }

    /** The copy on the phone, reporting each clear's answer, so a test can wait for the signed-out cleanup. */
    private class ReportedClears(
        private val userData: LocalUserData,
    ) : LocalUserData by userData {
        val answers = Channel<Boolean>(Channel.UNLIMITED)

        override suspend fun clear(): Boolean = userData.clear().also { answers.send(it) }
    }

    private class CrashReportsChoice(
        private var on: Boolean,
    ) : CrashReports {
        override suspend fun isSending(): Boolean = on

        override suspend fun setSending(on: Boolean): Boolean {
            this.on = on
            return true
        }
    }

    /** Credential Manager is M1-66's: here only that sign-out clears its state. */
    private class FakeCredentialState : GoogleCredentials {
        var cleared = 0

        override suspend fun idToken(): GoogleIdToken = GoogleIdToken.Failed

        override suspend fun clearCredentialState() {
            cleared++
        }
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val POLL_MS = 50L
        const val PENDING_WRITES_TIMEOUT_MS = 2_000L
        const val NAME = "Test Person"
        const val PHOTO = "https://example.com/photo.png"
    }
}
