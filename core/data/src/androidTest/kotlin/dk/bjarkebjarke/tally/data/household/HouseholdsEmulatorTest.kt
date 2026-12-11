package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.INVITE_PAGE
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.LEAVE_BATCH_INVITES
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

// trace: M1-18 HH-01.1 HH-01.3 HH-02.2 HH-02.3 HH-05.1 HH-05.2 HH-06.7 HH-06.8

/**
 * M1-18, M1-100, M1-101, M1-187, M1-31.1 and M1-31.2 against the Auth and Firestore emulators (`ui` job) with the
 * project's rules: create a household, invite to it, join it, read it, revoke, leave it, and the start-up self-heal
 * over [FirestoreHouseholdStart] (HH-01 to HH-03, HH-05, HH-06, P6, P8, PLAN 3.1 Reads, Leave and users/{uid}) with
 * up to four users, each a Google-style account (a verified email) whose `users/{uid}` holds no household and, unless a
 * test says otherwise, a name (AUTH-12). A user switch starts a new Firestore instance, as the app's sign-out does
 * (M1-14), so no write goes out under the previous user. Its `internal` members are the fixture of
 * [RemoveMemberEmulatorTest], [TransferOwnershipEmulatorTest] and [DeleteHouseholdEmulatorTest] (this class is at
 * detekt's LargeClass limit).
 */
@RunWith(AndroidJUnit4::class)
class HouseholdsEmulatorTest {
    internal lateinit var auth: FirebaseAuth
    internal lateinit var session: FirestoreSession
    private val tokens = mutableMapOf<String, String>()
    private var now = System.currentTimeMillis()
    internal val names = MemoryNameStore()
    internal val households by lazy { FirestoreHouseholds(session, auth, names) { now } }
    private val details by lazy { FirestoreHouseholdDetails(session, auth, names) { now } }
    internal val start by lazy { FirestoreHouseholdStart(session, auth, names) }

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        FirebaseEmulator.restoreProjectRules()
        val app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        auth = FirebaseAuth.getInstance(app)
        session = FirestoreSession { FirebaseEmulator.firestore(app) }
    }

    @After
    fun tearDown() {
        if (::session.isInitialized) emulatorTest { session.clear() }
        if (::auth.isInitialized) auth.signOut()
    }

    @Test
    fun theCreatorIsTheOwnerAndOnlyMemberAndInvitesToTheHousehold() =
        emulatorTest {
            val ann = signIn("Ann")
            assertEquals(Membership.Failed, households.create("  ")) // the rules refuse a blank name
            val home = member(households.create(" Home "))
            val household = fields("households/$home", "name", "createdBy", "ownerUid", "deleted")
            assertEquals(listOf("Home", ann, ann, false), household)
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))
            assertEquals(listOf(home), fields("users/$ann", "householdId"))

            val code = checkNotNull(households.inviteCode(home))
            assertTrue(code, code.startsWith("${home}_"))
            assertEquals(
                listOf(home, "Home", ann),
                fields("invites/$code", "householdId", "householdName", "createdBy"),
            )
            assertEquals(now + Invites.LIFETIME_MS, read("invites/$code").getDate("expiresAt")?.time)

            val bob = signIn("Bob")
            // not a member: the household read is refused
            assertEquals(InviteResult.Failed, households.createInvite(home))
            assertEquals(InviteLookup.Open("Home"), households.invite(code))
            assertEquals(Membership.Member(home), households.join(code))
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob")), members(home))
            assertEquals(listOf(code), fields("households/$home/members/$bob", "viaInvite"))
            assertEquals(listOf(home), fields("users/$bob", "householdId"))

            val cat = signIn("Cat")
            assertEquals(InviteLookup.Unusable, households.invite(code)) // used up: the rules deny the read
            assertEquals(Membership.InviteUnusable, households.join(code))
            assertEquals(listOf(null), fields("users/$cat", "householdId"))
        }

    @Test
    fun anInviteIsUnusableExpiredRevokedNeverMadeOrUnderATombstone() =
        emulatorTest {
            signIn("Ann")
            val home = member(households.create("Home"))
            val (revoked, open) = List(2) { checkNotNull(households.inviteCode(home)) }
            now -= 8 * DAY_MS
            val expired = checkNotNull(households.inviteCode(home)) // the rules take any expiry up to 7 days
            now += 8 * DAY_MS
            session
                .firestore()
                .document("invites/$revoked")
                .delete()
                .await() // its creator revokes it (HH-02)
            val neverMade = Invites.newCode(home, SecureRandom())

            val bob = signIn("Bob")
            for (code in listOf(expired, revoked, neverMade, "not-an-invite", "invites/$open", "$open/x")) {
                assertEquals(code, InviteLookup.Unusable, households.invite(code))
                assertEquals(code, Membership.InviteUnusable, households.join(code))
            }
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
            assertEquals(InviteLookup.Open("Home"), households.invite(open)) // no refused join used it up

            signIn("Ann")
            session
                .firestore()
                .document("households/$home")
                .update("deleted", true, "name", "", "createdBy", null)
                .await()
            signIn("Bob")
            assertEquals(InviteLookup.Unusable, households.invite(open))
            assertEquals(Membership.InviteUnusable, households.join(open))
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
        }

    @Test
    fun aCallWhileASignOutTerminatesTheInstanceFailsAndThrowsNothing() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            session.firestore().terminate().await() // the first step of a sign-out's clear(), not finished yet

            assertEquals(Membership.Failed, households.create("Second"))
            assertEquals(InviteResult.Failed, households.createInvite(home))
            assertEquals(InviteLookup.Failed, households.invite(code))
            assertEquals(Membership.Failed, households.join(code))
            assertEquals(listOf(HouseholdState.Failed), details.household(home).toList())
            assertEquals(listOf(null), details.members(home).toList())
            assertNull(details.openInvites(home))
            assertFalse(details.revokeInvite(code))
            assertEquals(ann, start.signedInUid())
            assertNull(start.read(ann))
            assertFalse(start.clear(ann))
            assertEquals(Leaving.Failed, households.leave(home)) // not Owner: the household read fails
            assertEquals(Removal.Failed, households.removeMember(home, ann.reversed()))
            assertFalse(start.deleteRemovedMarkers(ann, home))
        }

    @Test
    fun noSecondHouseholdAndNoneWithoutASavedNameOrSignedOut() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            assertEquals(Membership.AlreadyInHousehold, households.create("Second"))
            assertEquals(listOf(home), fields("users/$ann", "householdId"))
            val code = checkNotNull(households.inviteCode(home))

            val bob = signIn("Bob")
            val away = member(households.create("Away"))
            assertEquals(Membership.AlreadyInHousehold, households.join(code))
            assertEquals(listOf(away), fields("users/$bob", "householdId"))
            assertNull(start.read(bob.reversed())) // only the signed-in user's
            assertFalse(start.clear(bob.reversed()))
            assertFalse(start.deleteRemovedMarkers(bob.reversed(), away))
            assertFalse(start.clear(bob)) // the owner of the live household: the rules refuse it (M1-08)
            assertEquals(listOf(away), fields("users/$bob", "householdId"))

            val dan = signIn("Dan", nameSaved = false)
            assertEquals(Membership.Failed, households.create("Home"))
            assertEquals(Membership.Failed, households.join(code))
            assertEquals(listOf(null), fields("users/$dan", "householdId"))
            assertEquals(InviteLookup.Open("Home"), households.invite(code)) // nothing used it up

            auth.signOut()
            assertEquals(Membership.Failed, households.create("Home"))
            assertEquals(InviteResult.Failed, households.createInvite(home))
            assertEquals(InviteLookup.Failed, households.invite(code))
            assertEquals(Membership.Failed, households.join(code))
            assertEquals(listOf(HouseholdState.Failed), details.household(home).toList()) // not Gone: no refusal
            assertEquals(listOf(null), details.members(home).toList())
            assertNull(details.openInvites(home))
            assertFalse(details.revokeInvite(code))
            assertNull(start.signedInUid())
            assertNull(start.read(dan))
            assertFalse(start.clear(dan))
            assertEquals(Leaving.Failed, households.leave(away))
            assertEquals(Removal.Failed, households.removeMember(away, bob))
            assertFalse(start.deleteRemovedMarkers(dan, away))
        }

    @Test
    fun membersReadTheLiveHouseholdEachReadSavingItsNameAndATombstoneLeavesTheSavedName() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home)) // a read of the live household doc too
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())
            val second = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            names.save(HouseholdNameCopy("away", "Away")) // a copy of another household
            assertEquals(Membership.Member(home), households.join(code))
            assertEquals(HouseholdState.Live("Home", ann), details.household(home).first())
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())

            val cat = signIn("Cat")
            names.save(HouseholdNameCopy("away", "Away"))
            assertEquals(HouseholdState.Gone, details.household(home).first()) // not a member: refused
            assertEquals(listOf(null), details.members(home).toList()) // refused, and the flow ends
            assertEquals(HouseholdNameCopy("away", "Away"), names.copy())
            assertEquals(Membership.Member(home), households.join(second))
            val all = listOf(HouseholdMember(ann, "Ann"), HouseholdMember(bob, "Bob"), HouseholdMember(cat, "Cat"))
            assertEquals(all.sortedBy { it.uid }, details.members(home).first { it?.size == 3 })

            signIn("Ann")
            session
                .firestore()
                .document("households/$home")
                .update("deleted", true, "name", "", "createdBy", null)
                .await()
            signIn("Bob")
            names.save(HouseholdNameCopy(home, "Home"))
            assertEquals(HouseholdState.Gone, details.household(home).first()) // the tombstone read (M1-08)
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy()) // not the tombstone's empty name
            assertEquals(listOf(null), details.members(home).toList())
            assertNull(details.openInvites(home))
        }

    @Test
    fun aMemberRevokesAndCleansUpTheirOwnInvitesAndTheOwnerAllOfTheHouseholds() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            now -= 8 * DAY_MS
            checkNotNull(households.inviteCode(home)) // expired: Ann's cleanup deletes it
            now += 8 * DAY_MS
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val (bobOpen, bobRevoked) = List(2) { checkNotNull(households.inviteCode(home)) }
            now -= 8 * DAY_MS
            val bobExpired = checkNotNull(households.inviteCode(home))
            now += 8 * DAY_MS

            // Bob lists only his own and deletes his expired one; Ann's expired one is not his to see
            names.save(HouseholdNameCopy("away", "Away"))
            assertEquals(setOf(bobOpen, bobRevoked), codes(details.openInvites(home)))
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy()) // its household read saves the copy
            assertTrue(details.revokeInvite(bobRevoked))
            assertFalse(details.revokeInvite(toCat)) // neither its creator nor the owner (HH-02)
            assertFalse(details.revokeInvite(bobRevoked)) // already gone
            assertFalse(details.revokeInvite(bobExpired)) // Bob's cleanup deleted it
            assertFalse(details.revokeInvite("not-an-invite"))
            assertEquals(setOf(bobOpen), codes(details.openInvites(home)))

            signIn("Ann") // the owner sees the household's invites, Bob's too, and revokes his
            assertEquals(setOf(toCat, bobOpen), codes(details.openInvites(home)))
            assertTrue(details.revokeInvite(bobOpen))
            assertEquals(setOf(toCat), codes(details.openInvites(home)))
            val left =
                session
                    .firestore()
                    .collection("invites")
                    .whereEqualTo("householdId", home)
                    .get(Source.SERVER)
                    .await()
            assertEquals(setOf(toCat), left.documents.map { it.id }.toSet()) // the expired ones are deleted
            val annAndBob = listOf(HouseholdMember(ann, "Ann"), HouseholdMember(bob, "Bob")).sortedBy { it.uid }
            assertEquals(annAndBob, details.members(home).first { it?.size == 2 })

            val cat = signIn("Cat") // not a member
            assertNull(details.openInvites(home))
            assertFalse(details.revokeInvite(toCat))
            assertEquals(Membership.Member(home), households.join(toCat))
            assertEquals(listOf(home), fields("users/$cat", "householdId"))
        }

    @Test
    fun aRemovedMembersStartRaisesTheRemovalNoticeWithTheCopysNameAndItsAcknowledgementClears() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            names.save(HouseholdNameCopy("away", "Away"))
            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Live(ann)), start.read(bob))
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy()) // the live read saved the copy
            assertNull(SelfHealNotices(start, names).pending().first()) // a member: nothing to heal
            assertFalse(start.clear(bob)) // a member of the live household: the rules refuse it (M1-08)
            assertEquals(listOf(home), fields("users/$bob", "householdId"))
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))

            signIn("Ann")
            removeMember(home, bob)
            removeMember(home, cat)

            signIn("Bob")
            names.save(HouseholdNameCopy(home, "Home"))
            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Refused), start.read(bob))
            val notices = SelfHealNotices(start, names)
            assertEquals(HouseholdNotice.Removed("Home"), notices.pending().first())
            assertEquals(listOf(home), fields("users/$bob", "householdId")) // no write before the user saw it
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())
            notices.acknowledge()
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
            assertNull(names.copy())
            assertNull(notices.pending().first())
            assertEquals(HouseholdFacts.NoHousehold, start.read(bob))

            signIn("Cat")
            names.save(HouseholdNameCopy("away", "Away")) // a copy of another household gives no name
            val cats = SelfHealNotices(start, names)
            assertEquals(HouseholdNotice.Removed(null), cats.pending().first())
            cats.acknowledge()
            assertEquals(listOf(null), fields("users/$cat", "householdId"))
            assertNull(names.copy())
        }

    @Test
    fun underATombstoneAMembersStartDeletesTheOwnMemberDocThenClears() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            assertEquals(HouseholdState.Live("Home", ann), details.household(home).first()) // the device saw the name
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))

            signIn("Ann")
            softDelete(home) // the owner's start would resume the cleanup (DeleteHouseholdEmulatorTest)
            session
                .firestore()
                .document("households/$home/members/$cat")
                .delete()
                .await() // the cleanup reaches Cat

            signIn("Bob") // the cleanup has not reached Bob's member doc
            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Tombstone(ann)), start.read(bob))
            val left = SelfHealNotices(start, names)
            assertEquals(HouseholdNotice.HouseholdDeleted("Home"), left.pending().first())
            assertTrue(read("households/$home/members/$bob").exists()) // no write before the user saw it
            left.acknowledge()
            assertFalse(read("households/$home/members/$bob").exists()) // P6, before the clear (M1-08)
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
            assertNull(names.copy())
            assertNull(left.pending().first())

            signIn("Cat") // after the owner's cleanup reached Cat: the clear alone
            names.save(HouseholdNameCopy("away", "Away")) // a copy of another household gives no name
            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Tombstone(ann)), start.read(cat))
            val cleanedUp = SelfHealNotices(start, names)
            assertEquals(HouseholdNotice.HouseholdDeleted(null), cleanedUp.pending().first())
            assertEquals(listOf(home), fields("users/$cat", "householdId")) // no write before the user saw it
            cleanedUp.acknowledge()
            assertEquals(listOf(null), fields("users/$cat", "householdId"))
            assertNull(names.copy())
            assertNull(cleanedUp.pending().first())
        }

    @Test
    fun aCrashBetweenTheOwnMemberDocsDeleteAndTheClearLeavesHh06AndTheNextStartFinishesTheClear() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            signIn("Ann")
            softDelete(home)

            signIn("Bob")
            names.save(HouseholdNameCopy(home, "Home"))
            assertFalse(start.deleteOwnMember(ann, home)) // the uid guard: another uid writes nothing (checked below)
            val crashed = SelfHealNotices(EndsBeforeTheClear(start), names)
            assertEquals(HouseholdNotice.HouseholdDeleted("Home"), crashed.pending().first())
            crashed.acknowledge()
            assertFalse(read("households/$home/members/$bob").exists())
            assertEquals(listOf(home), fields("users/$bob", "householdId"))
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy()) // kept with householdId (HH-06 name)

            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Tombstone(ann)), start.read(bob))
            val next = SelfHealNotices(start, names) // the next start
            assertEquals(HouseholdNotice.HouseholdDeleted("Home"), next.pending().first())
            next.acknowledge()
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
            assertNull(names.copy())
            assertEquals(HouseholdFacts.NoHousehold, start.read(bob))

            signIn("Ann") // the own path: under the tombstone Bob may not get members/{ann} (the members get rule)
            assertTrue(read("households/$home/members/$ann").exists())
        }

    @Test
    fun anOfflineAcknowledgementNeverClearsWithoutDeletingTheCopyAndTheNextStartFinishesIt() =
        emulatorTest {
            signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            signIn("Ann")
            removeMember(home, bob)
            signIn("Bob")
            names.save(HouseholdNameCopy(home, "Home"))
            val notices = SelfHealNotices(start, names, timeoutMs = OFFLINE_TIMEOUT_MS)
            assertEquals(HouseholdNotice.Removed("Home"), notices.pending().first())

            session.firestore().disableNetwork().await() // offline when the user taps OK
            notices.acknowledge()
            session.firestore().enableNetwork().await()
            session.firestore().waitForPendingWrites().await() // a clear queued offline has landed by now
            val cleared = fields("users/$bob", "householdId") == listOf(null)
            assertEquals(cleared, names.copy() == null) // the copy goes exactly when householdId does (HH-06 name)

            val next = SelfHealNotices(start, names) // the next start, online
            assertEquals(if (cleared) null else HouseholdNotice.Removed("Home"), next.pending().first())
            next.acknowledge()
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
            assertNull(names.copy())
        }

    @Test
    fun anUnverifiedUsersReadFailsSoARefusedMemberReadIsNeverTakenForARemoval() =
        emulatorTest {
            signIn("Ann")
            val home = member(households.create("Home"))
            check(session.clear())
            auth.createUserWithEmailAndPassword("eve-${UUID.randomUUID()}@example.com", "correct-horse-battery").await()
            val eve = checkNotNull(auth.currentUser).uid
            FirebaseEmulator.loadAllowAllRules() // the state the rules let no unverified user write
            try {
                val db = session.firestore()
                db.document("users/$eve").set(mapOf("householdId" to home, "name" to "Eve")).await()
                db
                    .document(
                        "households/$home/members/$eve",
                    ).set(mapOf("role" to "member", "displayName" to "Eve"))
                    .await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            names.save(HouseholdNameCopy(home, "Home"))

            assertNull(start.read(eve)) // the own users doc reads, the member-path get needs signedIn()
            assertNull(SelfHealNotices(start, names).pending().first())
            assertFalse(start.clear(eve)) // the own member doc is there
            assertEquals(listOf(home), fields("users/$eve", "householdId"))
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())
        }

    @Test
    fun theCurrentMembershipIsOneLiveCollectionThroughACreateASignOutAndAnotherUser() =
        emulatorTest {
            val signedOut = FirestoreCurrentMembership(session, auth).current()
            check(session.clear())
            auth.signOut()
            assertNull(signedOut.first())

            // One collection from before the changes: a one-shot read of the doc, or of the user, never emits them.
            val ann = signIn("Ann")
            val seen = Channel<CurrentUser?>(Channel.UNLIMITED)
            val collecting = launch { FirestoreCurrentMembership(session, auth).current().collect { seen.send(it) } }
            try {
                seen.until(CurrentUser(ann, null))
                val home = member(households.create("Home"))
                seen.until(CurrentUser(ann, home)) // the create's write reaches the open listener
                auth.signOut()
                seen.until(null) // signed out: the flow goes on, as null
                val bob = signIn("Bob")
                seen.until(CurrentUser(bob, null)) // another user: the doc followed is Bob's
            } finally {
                collecting.cancel()
            }
        }

    /** Takes emissions (each a latest-state snapshot, so repeats and earlier states pass) until [expected] arrives. */
    private suspend fun Channel<CurrentUser?>.until(expected: CurrentUser?) {
        while (receive() != expected) continue
    }

    @Test
    fun aMemberWithMoreThanEightOpenInvitesLeavesWithThemAndTheNameCopyGoes() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val kept = checkNotNull(households.inviteCode(home))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            moveInviteWindow(home) // Ann's 2 and Bob's 19 would be 21 in one window (M2-15)
            repeat(LEAVER_INVITES) { checkNotNull(households.inviteCode(home)) } // two pages and a full batch
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())

            assertEquals(Leaving.Left, households.leave(home))
            assertFalse(read("households/$home/members/$bob").exists()) // the own path, readable anywhere
            assertEquals(listOf(null), fields("users/$bob", "householdId"))
            assertNull(names.copy()) // HH-06 household name: gone with householdId

            signIn("Ann")
            assertEquals(setOf(kept), invitesOf(home)) // the owner lists all of the household's
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))
        }

    @Test
    fun theOwnersLeaveAndARemovedMembersLeaveAreRefusedAndWriteNothing() =
        emulatorTest {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val anns = setOf(code) + List(OVER_THE_BATCH) { checkNotNull(households.inviteCode(home)) }
            assertEquals(Leaving.Owner, households.leave(home)) // !O(uid): no page of invite deletes went first
            assertEquals(anns, invitesOf(home))
            assertTrue(read("households/$home/members/$ann").exists())
            assertEquals(listOf(home), fields("users/$ann", "householdId"))
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())

            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobs = List(OVER_THE_BATCH) { checkNotNull(households.inviteCode(home)) }.toSet()
            signIn("Ann")
            removeMember(home, bob)
            signIn("Bob")
            assertEquals(Leaving.NotMember, households.leave(home)) // M(uid) fails: the self-heal settles it
            assertEquals(listOf(home), fields("users/$bob", "householdId"))
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())

            signIn("Ann")
            assertEquals(anns - code + bobs, invitesOf(home)) // the join used Ann's code; Bob's are all still there
        }

    @Test
    fun aLeaveWhoseInviteQueryIsDeniedReadsAgainAndEndsAsNotMember() =
        emulatorTest {
            signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobs = List(OVER_THE_BATCH) { checkNotNull(households.inviteCode(home)) }.toSet()
            names.onSave = {
                // between the Leave's household read and its invite query: a removal, in effect
                session
                    .firestore()
                    .document("households/$home/members/$bob")
                    .delete()
                    .await()
            }

            assertEquals(Leaving.NotMember, households.leave(home)) // denied query, then the refused read
            assertEquals(listOf(home), fields("users/$bob", "householdId")) // no batch: the self-heal clears it
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())
            signIn("Ann")
            assertEquals(bobs, invitesOf(home)) // no page went out
        }

    /** The codes of [householdId]'s invites, as its signed-in owner lists them (PLAN 3.1 Query invites). */
    internal suspend fun invitesOf(householdId: String) =
        session
            .firestore()
            .collection("invites")
            .whereEqualTo("householdId", householdId)
            .get(Source.SERVER)
            .await()
            .map { it.id }
            .toSet()

    /**
     * Remove member's batch (PLAN 3.1), as the signed-in owner: the marker and the member doc's delete; the marker is
     * left, as by a process that ended before its delete.
     */
    internal suspend fun removeMember(
        householdId: String,
        uid: String,
    ) {
        val db = session.firestore()
        db
            .batch()
            .set(
                db.document("households/$householdId/removed/$uid"),
                mapOf("removedAt" to FieldValue.serverTimestamp()),
            ).delete(db.document("households/$householdId/members/$uid"))
            .commit()
            .await()
    }

    /**
     * Delete household's soft delete (PLAN 3.1), as the signed-in owner: the tombstone, its name cleared and its
     * `createdBy` null (Q1 A).
     */
    internal suspend fun softDelete(householdId: String) {
        session
            .firestore()
            .document("households/$householdId")
            .update("deleted", true, "name", "", "createdBy", null)
            .await()
    }

    /** Signs [name] in; the first time as a new account whose `users/{uid}` holds no household. */
    internal suspend fun signIn(
        name: String,
        nameSaved: Boolean = true,
    ): String {
        check(session.clear())
        val first = name !in tokens
        auth.signInWithCredential(GoogleAuthProvider.getCredential(googleToken(name), null)).await()
        val uid = checkNotNull(auth.currentUser).uid
        if (first) {
            val user = mapOf("householdId" to null) + if (nameSaved) mapOf("name" to name) else emptyMap()
            session
                .firestore()
                .document("users/$uid")
                .set(user)
                .await()
        }
        return uid
    }

    /** [name]'s fake Google ID token, the same at every sign-in (and for the recent sign-in of an account deletion). */
    internal fun googleToken(name: String) =
        tokens.getOrPut(name) { googleIdToken("$name-${UUID.randomUUID()}@example.com") }

    private fun codes(invites: List<OpenInvite>?) = checkNotNull(invites).map { it.code }.toSet()

    internal fun member(result: Membership) = checkNotNull((result as? Membership.Member)?.householdId) { "$result" }

    internal suspend fun read(path: String) =
        session
            .firestore()
            .document(path)
            .get(Source.SERVER)
            .await()

    private suspend fun fields(
        path: String,
        vararg keys: String,
    ) = read(path).let { doc -> keys.map { doc[it] } }

    /** Each member's role and name, read as the signed-in member (PLAN 3.1 Reads). */
    internal suspend fun members(householdId: String) =
        session.firestore().collection("households/$householdId/members").get(Source.SERVER).await().associate {
            it.id to listOf(it["role"], it["displayName"])
        }

    /** The Auth emulator takes strict JSON claims as a fake Google ID token; `sub` is the Google account id. */
    private fun googleIdToken(email: String) =
        JSONObject()
            .put("sub", "google-$email")
            .put("email", email)
            .put("email_verified", true)
            .toString()

    /** A hung emulator call fails its test instead of the whole `ui` job. */
    internal fun emulatorTest(block: suspend CoroutineScope.() -> Unit) {
        runBlocking { withTimeout(TEST_TIMEOUT_MS, block) }
    }

    /** [start] in a process that ends before the clear (after P6's delete or the cleanup). */
    internal class EndsBeforeTheClear(
        private val start: HouseholdStart,
    ) : HouseholdStart by start {
        override suspend fun clear(uid: String) = false
    }

    /** The app-private store, in memory: one copy for the device, whoever signs in. */
    internal class MemoryNameStore : HouseholdNameStore {
        private var saved: HouseholdNameCopy? = null

        /** Runs once, after the next save. */
        var onSave: (suspend () -> Unit)? = null

        override suspend fun copy() = saved

        override suspend fun save(copy: HouseholdNameCopy) {
            saved = copy
            onSave?.also { onSave = null }?.invoke()
        }

        override suspend fun delete(): Boolean {
            saved = null
            return true
        }
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val DAY_MS = 86_400_000L
        const val OFFLINE_TIMEOUT_MS = 3_000L

        /** More than [LEAVE_BATCH_INVITES] and [INVITE_PAGE]: a Leave deletes 11 in two pages, then 8 in its batch. */
        const val LEAVER_INVITES = 19

        /** One more invite than the Leave batch takes, so a Leave would delete a page before its batch. */
        const val OVER_THE_BATCH = 9
    }
}
