package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SlowLink
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-156.1 HH-06.8

/**
 * M2-156.1 against the Auth and Firestore emulators (`ui` job) with the project's rules: Bob, removed, says OK on a
 * phone whose connection is lost between the unshare's query and its page ([SlowLink]). The page does not land later,
 * over a rejoin and a share on his other device, which is the fixture's. M2-173.1: a list deleted on the phone in that
 * moment does not keep the others shared.
 */
@RunWith(AndroidJUnit4::class)
class LateUnshareEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aPageLostWithTheConnectionDoesNotLandAfterARejoinAndAShareOnAnotherDevice() =
        onBobsPhone(shares = 1) { phone, removed ->
            phone.okThatLosesTheConnection(removed)
            assertEquals(listOf(removed.home), sharedWith(removed)) // nothing landed
            cleanUp()
            assertEquals(listOf(null), sharedWith(removed))
            assertEquals(Membership.Member(removed.home), households.join(removed.nextInvite))
            assertEquals(ListSharing.Done, lists.share(removed.lists.single()))

            phone.reconnected()
            assertEquals(listOf(removed.home), sharedWith(removed)) // still shared
            assertEquals(listOf(removed.home), fields("users/${removed.bob}", "householdId"))
            assertEquals(false, phone.start.unshared) // the page had failed: nothing of it was still on its way
        }

    /** The page itself is on its way when the self-heal gives up, and reaches the server after the rejoin. */
    @Test
    fun aPageStalledOnItsWayIsRefusedAfterARejoinAndAShareOnAnotherDevice() =
        onBobsPhone(shares = 1) { phone, removed ->
            sharedStaysAfterAStallAt("/lists/${removed.lists.single()}", phone, removed)
        }

    /** What the phone asks before the page is stalled; its answer comes after the rejoin and fits it. */
    @Test
    fun aReadStalledBeforeThePageSendsNoPageAfterARejoinAndAShareOnAnotherDevice() =
        onBobsPhone(shares = 1) { phone, removed ->
            sharedStaysAfterAStallAt("/users/${removed.bob}", phone, removed)
        }

    private suspend fun HouseholdsEmulatorFixture.sharedStaysAfterAStallAt(
        text: String,
        phone: Phone,
        removed: Removed,
    ) {
        phone.unshareThatStallsAt(text, removed)
        cleanUp()
        assertEquals(Membership.Member(removed.home), households.join(removed.nextInvite))
        assertEquals(ListSharing.Done, lists.share(removed.lists.single()))

        phone.reconnected()
        assertNull(phone.notices().startCheck()) // a member again; the reads go out after what was stalled
        assertEquals(listOf(removed.home), sharedWith(removed)) // still shared
        assertEquals(listOf(removed.home), fields("users/${removed.bob}", "householdId"))
    }

    @Test
    fun withoutARejoinTheNextStartUnsharesThePageLostWithTheConnectionAndClears() =
        onBobsPhone(shares = 1) { phone, removed ->
            phone.okThatLosesTheConnection(removed)
            phone.reconnected()
            assertEquals(listOf(removed.home), sharedWith(removed)) // nothing queued
            assertEquals(listOf(removed.home), fields("users/${removed.bob}", "householdId")) // kept

            val next = phone.notices()
            assertTrue(next.startCheck() is HouseholdNotice.Removed)
            next.acknowledge()
            assertEquals(listOf(null), sharedWith(removed))
            assertEquals(listOf(null), fields("users/${removed.bob}", "householdId"))
        }

    @Test
    fun aSelfHealUnsharesMoreThanOnePageAndOnlyTheListsOfTheSignedInUser() =
        onBobsPhone(shares = UNSHARE_PAGE + 1) { phone, removed ->
            assertFalse(phone.start.unshareOwnLists(removed.ann, removed.home))
            assertEquals(List(UNSHARE_PAGE + 1) { removed.home }, sharedWith(removed))
            assertTrue(phone.start.unshareOwnLists(removed.bob, removed.home))
            assertEquals(List(UNSHARE_PAGE + 1) { null }, sharedWith(removed))
            assertTrue(phone.start.unshareOwnLists(removed.bob, removed.home)) // nothing left: still done
            signIn("Ann")
            assertEquals(listOf(removed.home), fields("lists/${removed.anns}", "sharedWith"))
        }

    // trace: M2-173.1 HH-06.6
    @Test
    fun aListDeletedAsThePageLeavesThePhoneDoesNotStopTheRestOfTheSelfHeal() =
        onBobsPhone(shares = 3, householdDeleted = true) { phone, bobs ->
            val gone = bobs.lists.first()
            val deleted = CompletableDeferred<Unit>()
            phone.link.beforeSending("/lists/$gone") {
                deleteAsTheResume(gone)
                deleted.complete(Unit)
            }
            val notices = phone.notices()
            assertTrue(notices.startCheck() is HouseholdNotice.HouseholdDeleted)
            notices.acknowledge()
            assertTrue(deleted.isCompleted) // after the query, before the page got to the server
            assertEquals(listOf(null, null), bobs.lists.drop(1).map { read("lists/$it")["sharedWith"] })
            assertEquals(true, phone.start.unshared)
            assertFalse(read("households/${bobs.home}/members/${bobs.bob}").exists()) // P6
            assertEquals(listOf(null), fields("users/${bobs.bob}", "householdId"))
        }

    // trace: M2-173.1
    @Test
    fun aPageDeniedInEveryTryStopsTheSelfHealBeforeP6AndTheClear() =
        onBobsPhone(shares = 1, householdDeleted = true) { phone, bobs ->
            schemaVersion(bobs.lists.single(), JSONObject().put("stringValue", "1")) // the rules deny its update
            val notices = phone.notices()
            assertTrue(notices.startCheck() is HouseholdNotice.HouseholdDeleted)
            notices.acknowledge()
            assertEquals(false, phone.start.unshared)
            assertEquals(listOf(bobs.home), sharedWith(bobs))
            assertTrue(read("households/${bobs.home}/members/${bobs.bob}").exists())
            assertEquals(listOf(bobs.home), fields("users/${bobs.bob}", "householdId")) // the next start does it again
        }

    // trace: M2-173.1
    @Test
    fun aPageRefusedAfterARejoinAndAShareOnAnotherDeviceIsNotSentAgain() =
        onBobsPhone(shares = 1) { phone, removed ->
            val notices = phone.notices()
            assertTrue(notices.startCheck() is HouseholdNotice.Removed)
            val shared = CompletableDeferred<Unit>()
            phone.link.beforeSending("/lists/${removed.lists.single()}") {
                // the page is held back meanwhile
                shared.completeWith(
                    runCatching {
                        runBlocking {
                            cleanUp()
                            assertEquals(Membership.Member(removed.home), households.join(removed.nextInvite))
                            assertEquals(ListSharing.Done, lists.share(removed.lists.single()))
                        }
                    },
                )
            }
            notices.acknowledge()
            shared.await()
            assertEquals(false, phone.start.unshared) // refused within the time limit, not given up on
            assertEquals(listOf(removed.home), sharedWith(removed)) // still shared
        }

    // trace: M2-173.1 HH-06.6
    @Test
    fun threeListsTheStartsResumeDeletesOneAfterTheOtherDoNotStopTheSelfHeal() =
        onBobsPhone(shares = 4, householdDeleted = true) { phone, bobs ->
            val flagged = bobs.lists.dropLast(1)
            flagged.forEach { flag(session, it).await() }

            fun deleteAsItsPageLeaves(next: Int) {
                val id = flagged.getOrNull(next) ?: return
                phone.link.beforeSending("/lists/$id") {
                    deleteAsTheResume(id)
                    deleteAsItsPageLeaves(next + 1)
                }
            }
            deleteAsItsPageLeaves(0)
            val notices = phone.notices()
            assertTrue(notices.startCheck() is HouseholdNotice.HouseholdDeleted)
            notices.acknowledge()
            assertEquals(true, phone.start.unshared)
            assertNull(read("lists/${bobs.lists.last()}")["sharedWith"])
            assertEquals(listOf(null), fields("users/${bobs.bob}", "householdId"))
        }

    // trace: M2-173.1
    @Test
    fun aListWhoseDeleteIsOnlyQueuedOnThisPhoneIsNotLeftOutOfTheUnshare() =
        onBobsPhone(shares = 1) { phone, removed ->
            HeldDocument("lists/${removed.lists.single()}").use {
                // The server does not take the flag while the document is held. A queued flag can still be lost, and
                // nothing would then unshare the list.
                flag(phone.session, removed.lists.single())
                assertFalse(phone.start.unshareOwnLists(removed.bob, removed.home)) // sent, and refused as well
            }
        }

    /** Delete list's first write (PLAN 3.1), as the signed-in user of [session]. */
    private fun flag(
        session: FirestoreSession,
        listId: String,
    ) = session
        .firestore()
        .document("lists/$listId")
        .update(mapOf("deleting" to true, "updatedAt" to FieldValue.serverTimestamp()))

    private class Removed(
        val home: String,
        val ann: String,
        val bob: String,
        val anns: String,
        val lists: List<String>,
        val nextInvite: String,
    )

    /**
     * Bob, signed in: removed from Ann's household, or that [householdDeleted]; [shares] lists of his still shared, one
     * more invite to join by.
     */
    private suspend fun HouseholdsEmulatorFixture.removedBob(
        shares: Int,
        householdDeleted: Boolean,
    ): Removed {
        val ann = signIn("Ann")
        val home = member(households.create("Home"))
        val (toBob, nextInvite) = List(2) { checkNotNull(households.inviteCode(home)) }
        val anns = shared()
        val bob = signIn("Bob")
        assertEquals(Membership.Member(home), households.join(toBob))
        val bobs = List(shares) { shared() }
        signIn("Ann")
        if (householdDeleted) softDelete(home) else removeMember(home, bob)
        signIn("Bob")
        return Removed(home, ann, bob, anns, bobs, nextInvite)
    }

    /** A new list of the signed-in user, shared with their household. */
    private suspend fun HouseholdsEmulatorFixture.shared(): String {
        val id = (lists.create(ListKind.PLAIN, "Shared") as ListCreation.Created).id
        session.firestore().waitForPendingWrites().await()
        assertEquals(ListSharing.Done, lists.share(id))
        return id
    }

    /** Bob's other device: OK on its notice. */
    private suspend fun HouseholdsEmulatorFixture.cleanUp() =
        SelfHealNotices(start, names, appScope).run {
            assertTrue(startCheck() is HouseholdNotice.Removed)
            acknowledge()
        }

    /** The `sharedWith` of Bob's lists, read from the server on his other device. */
    private suspend fun HouseholdsEmulatorFixture.sharedWith(removed: Removed) =
        removed.lists.map { read("lists/$it")["sharedWith"] }

    /** [start] that notes how its last unshare ended: null when the self-heal gave up on it. */
    private class Recording(
        private val start: HouseholdStart,
    ) : HouseholdStart by start {
        var unshared: Boolean? = null
            private set

        override suspend fun unshareOwnLists(
            uid: String,
            householdId: String,
        ): Boolean {
            unshared = null
            return start.unshareOwnLists(uid, householdId).also { unshared = it }
        }
    }

    /** Bob's phone behind [link]. */
    private inner class Phone(
        val link: SlowLink,
        val session: FirestoreSession,
        auth: FirebaseAuth,
    ) {
        private val names = HouseholdsEmulatorFixture.MemoryNameStore()
        val start = Recording(FirestoreHouseholdStart(session, auth, names, AndroidSectionTracer))

        fun notices() = SelfHealNotices(start, names, on.appScope)

        /** OK on the removal notice; the connection is lost as the phone sends the unshare of the first list. */
        suspend fun okThatLosesTheConnection(removed: Removed) {
            val notices = notices()
            assertTrue(notices.startCheck() is HouseholdNotice.Removed)
            val lost = CompletableDeferred<Unit>()
            link.beforeSending("/lists/${removed.lists.first()}") {
                lost.complete(Unit)
                link.cut()
            }
            notices.acknowledge()
            assertTrue(lost.isCompleted) // the query was answered and the page was on its way
            assertNull(notices.startCheck())
        }

        /** The self-heal's unshare, given up on while the link holds back the request that has [text]. */
        suspend fun unshareThatStallsAt(
            text: String,
            removed: Removed,
        ) {
            val stalled = CompletableDeferred<Unit>()
            link.beforeSending(text) {
                link.stall()
                stalled.complete(Unit)
            }
            coroutineScope {
                val unshare = launch { start.unshareOwnLists(removed.bob, removed.home) }
                stalled.await()
                unshare.cancel() // as the time limit does
            }
            assertNull(start.unshared) // no answer yet
        }

        /** The connection is back, and what the phone had queued was sent. */
        suspend fun reconnected() {
            link.restore()
            while (!online()) delay(RETRY_MS)
            assertTrue(session.awaitPendingWrites())
        }

        private suspend fun online() =
            try {
                val user = checkNotNull(start.signedInUid())
                started { session.firestore().document("users/$user").get(Source.SERVER) }.await().exists()
            } catch (expected: FirebaseFirestoreException) {
                false
            }
    }

    private fun onBobsPhone(
        shares: Int,
        householdDeleted: Boolean = false,
        block: suspend HouseholdsEmulatorFixture.(Phone, Removed) -> Unit,
    ) = on.emulatorTest {
        val removed = on.removedBob(shares, householdDeleted)
        SlowLink(FirebaseEmulator.HOST, FirebaseEmulator.FIRESTORE_PORT, delayMs = 0).use { link ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val app = FirebaseEmulator.slowApp(context, link.localPort)
            val auth = FirebaseAuth.getInstance(app)
            auth.signInWithCredential(GoogleAuthProvider.getCredential(on.googleToken("Bob"), null)).await()
            val session = FirestoreSession { FirebaseFirestore.getInstance(app) }
            try {
                on.block(Phone(link, session, auth), removed)
            } finally {
                session.clear()
                auth.signOut()
            }
        }
    }

    private companion object {
        const val RETRY_MS = 200L
    }
}
