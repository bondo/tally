package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.account.Renaming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M1-39.1 against the Auth and Firestore emulators (`ui` job) with the project's rules: `users/{uid}.name` (P9)
 * through [FirestoreProfileRepository.saveName], [FirestoreNameState] and (M1-39.4) the saved name, with the users
 * and helpers of [HouseholdsEmulatorTest] as the fixture. saveName must not throw and must not wait for the server
 * (R2-01 of M1-136): each test waits for the write itself before it reads the doc from the server.
 */
@RunWith(AndroidJUnit4::class)
class ProfileEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val profiles by lazy { FirestoreProfileRepository(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorTest.(scope: CoroutineScope) -> Unit) =
        on.emulatorTest { on.block(this) }

    /** saveName, then the wait for its write that saveName itself never makes, then the doc from the server. */
    private suspend fun HouseholdsEmulatorTest.saved(
        uid: String,
        name: String,
    ): Map<String, Any?>? {
        profiles.saveName(name)
        assertTrue(session.awaitPendingWrites())
        return read("users/$uid").data
    }

    // trace: M2-76
    @Test
    fun aNewAccountWithNoUsersDocGetsOneWithTheNameAndNoHousehold() =
        fixture {
            val ann = signIn("Ann")
            session
                .firestore()
                .document("users/$ann")
                .delete()
                .await()
            check(session.clear()) // a new account's instance: nothing cached, as right after create account
            assertEquals(mapOf("householdId" to null, "name" to "Ann Smith"), saved(ann, "Ann Smith"))
        }

    // trace: M2-76
    @Test
    fun aKnownDocWithoutANameKeepsItsHouseholdIdAndGetsTheName() =
        fixture {
            val ann = signIn("Ann", nameSaved = false)
            read("users/$ann") // the doc is in the cache, as the name gate's listener keeps it
            assertEquals(mapOf("householdId" to null, "name" to "Ann"), saved(ann, "Ann"))
            val home = member(households.create("Home"))
            read("users/$ann")
            assertEquals(mapOf("householdId" to home, "name" to "Annie"), saved(ann, "Annie"))
        }

    @Test
    fun anUnknownDocWithoutAHouseholdGetsTheNameAsAnUpdate() =
        fixture {
            val ann = signIn("Ann", nameSaved = false)
            check(session.clear()) // nothing cached: the whole doc, householdId null, over the server's doc
            assertEquals(mapOf("householdId" to null, "name" to "Ann"), saved(ann, "Ann"))
        }

    @Test
    fun anUnknownDocThatHoldsAHouseholdIsNotClearedTheRulesRefuseTheWholeDoc() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            check(session.clear()) // nothing cached: saveName writes the whole doc, householdId null
            assertEquals(mapOf("householdId" to home, "name" to "Ann"), saved(ann, "Annie"))
        }

    @Test
    fun aBlankNameAndOneOf51CodePointsAreRefusedAnd50NonBmpCodePointsAreSaved() =
        fixture {
            val ann = signIn("Ann")
            read("users/$ann")
            val fifty = "😀".repeat(50) // 50 code points, 100 UTF-16 units (P4)
            assertEquals(mapOf("householdId" to null, "name" to "Ann"), saved(ann, " "))
            assertEquals(mapOf("householdId" to null, "name" to "Ann"), saved(ann, fifty + "a"))
            assertEquals(mapOf("householdId" to null, "name" to fifty), saved(ann, fifty))
        }

    @Test
    fun offlineSaveNameReturnsAtOnceTheNameIsSeenLocallyAndSentLater() =
        fixture { scope ->
            val ann = signIn("Ann", nameSaved = false)
            read("users/$ann")
            val seen = Channel<Boolean>(Channel.UNLIMITED)
            val collecting = scope.launch { FirestoreNameState(session, auth).saved().collect { seen.send(it) } }
            try {
                seen.until(false)
                session.firestore().disableNetwork().await()
                withTimeout(OFFLINE_SAVE_MS) { profiles.saveName("Ann") } // no wait for the server
                seen.until(true) // the queued write is the local state at once
                session.firestore().enableNetwork().await()
                assertTrue(session.awaitPendingWrites())
                assertEquals("Ann", read("users/$ann")["name"])
            } finally {
                collecting.cancel()
            }
        }

    @Test
    fun theNameStateFollowsTheSignedInUsersDoc() =
        fixture { scope ->
            val ann = signIn("Ann")
            val seen = Channel<Boolean>(Channel.UNLIMITED)
            val collecting = scope.launch { FirestoreNameState(session, auth).saved().collect { seen.send(it) } }
            try {
                seen.until(true)
                signIn("Bob", nameSaved = false)
                seen.until(false) // Ann's listener ends at the sign-in's clear(), or Bob's doc has no name
                profiles.saveName("Bob")
                seen.until(true) // Bob's doc: the state follows the user signed in now
                auth.signOut()
                seen.until(false) // signed out: no name
                signIn("Ann")
                seen.until(true)
                session
                    .firestore()
                    .document("users/$ann")
                    .delete()
                    .await()
                seen.until(false) // no users doc: no name
            } finally {
                collecting.cancel()
            }
        }

    @Test
    fun theSavedNameFollowsTheSignedInUsersDocAndARename() =
        fixture { scope ->
            signIn("Ann")
            val seen = Channel<String?>(Channel.UNLIMITED)
            val collecting = scope.launch { profiles.savedName().collect { seen.send(it) } }
            try {
                seen.until("Ann")
                assertEquals(Renaming.Renamed, profiles.rename("Annie"))
                seen.until("Annie") // M1-39.4: Account's "Your name" shows the rename
                signIn("Bob", nameSaved = false)
                seen.until(null) // the sign-in's clear() ends Ann's listener
                assertNull(profiles.savedName().first()) // Bob's doc, read afresh: no name, not Ann's
                profiles.saveName("Bob")
                seen.until("Bob")
                auth.signOut()
                seen.until(null) // signed out: no name
            } finally {
                collecting.cancel()
            }
        }

    @Test
    fun saveNameNeverThrowsSignedOutOrOnATerminatedInstance() =
        fixture {
            val ann = signIn("Ann", nameSaved = false)
            // A sign-out's clear() under way: whichever of saveName's guards the SDK meets first (document(), the cache
            // read through `started`, the set through `started`) ends it quietly. A cache read that hangs on an
            // instance terminated while it runs (the 2 s limit) cannot be timed from here.
            session.firestore().terminate().await()
            profiles.saveName("Ann")
            check(session.clear())
            auth.signOut()
            profiles.saveName("Ann") // signed out: nothing to write
            signIn("Ann")
            assertEquals(mapOf("householdId" to null), read("users/$ann").data)
        }

    // trace: M2-368 AUTH-05.8

    /** The cache knows no doc, as right after a sign-in: only the server says whether a name is saved. */
    @Test
    fun saveNameIfNoneKeepsASavedNameAndSavesOneWhereThereIsNone() =
        fixture {
            val ann = signIn("Ann")
            check(session.clear())
            profiles.saveNameIfNone("Annie")
            assertTrue(session.awaitPendingWrites())
            assertEquals("Ann", read("users/$ann")["name"])

            val bob = signIn("Bob", nameSaved = false)
            check(session.clear())
            profiles.saveNameIfNone("Bob")
            assertTrue(session.awaitPendingWrites())
            assertEquals("Bob", read("users/$bob")["name"])
        }

    /** A sign-up whose answer was lost left no users doc at all. */
    @Test
    fun saveNameIfNoneWithNoUsersDocMakesOne() =
        fixture {
            val ann = signIn("Ann")
            session
                .firestore()
                .document("users/$ann")
                .delete()
                .await()
            check(session.clear())
            profiles.saveNameIfNone("Ann Smith")
            assertTrue(session.awaitPendingWrites())
            assertEquals(mapOf("householdId" to null, "name" to "Ann Smith"), read("users/$ann").data)
        }

    @Test
    fun saveNameIfNoneWithNoAnswerSavesNothing() =
        fixture {
            val ann = signIn("Ann", nameSaved = false)
            check(session.clear())
            session.firestore().disableNetwork().await()
            withTimeout(OFFLINE_SAVE_MS) { profiles.saveNameIfNone("Ann") }
            session.firestore().enableNetwork().await()
            assertTrue(session.awaitPendingWrites())
            assertNull(read("users/$ann")["name"])
        }

    /** Takes emissions until [expected] arrives (each a latest state, so repeats and earlier states pass). */
    private suspend fun <T> Channel<T>.until(expected: T) {
        while (receive() != expected) continue
    }

    private companion object {
        /** Far below the test's time limit: a saveName that waited for the server would never return offline. */
        const val OFFLINE_SAVE_MS = 5_000L
    }
}
