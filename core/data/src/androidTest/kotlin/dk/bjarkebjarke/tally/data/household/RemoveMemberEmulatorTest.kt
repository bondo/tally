package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.INVITE_PAGE
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.REMOVE_BATCH_INVITES
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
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

// trace: M1-31.3 HH-06.1

/**
 * M1-31.3 against the Auth and Firestore emulators (`ui` job) with the project's rules: Remove member (PLAN 3.1) over
 * [FirestoreHouseholds], and the owner's start deleting a marker a crash left (M1-31.3.1) over
 * [FirestoreHouseholdStart], with the users and helpers of [HouseholdsEmulatorFixture]. A refused removal
 * stops in the client before any write; the rules' own denials are tested in `firebase/test` (M1-11).
 */
@RunWith(AndroidJUnit4::class)
class RemoveMemberEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    // trace: M2-76
    @Test
    fun theOwnerRemovesAMemberWithTheirInvitesAndTheMarkerGoesAndAgainAfterARejoin() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, again, kept) = List(3) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            repeat(REMOVED_INVITES) { checkNotNull(households.inviteCode(home)) } // two pages and a full batch

            signIn("Ann")
            assertEquals(Removal.Removed, households.removeMember(home, bob))
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))
            assertEquals(setOf(again, kept), invitesOf(home)) // Bob's are all gone
            assertFalse(read("households/$home/removed/$bob").exists()) // deleted right after the batch

            signIn("Bob") // the removal self-heal, then a rejoin
            val notices = SelfHealNotices(start, names, on.appScope)
            assertEquals(HouseholdNotice.Removed("Home"), notices.startCheck())
            notices.acknowledge()
            assertEquals(Membership.Member(home), households.join(again))

            signIn("Ann") // remove again: the marker is created again
            assertEquals(Removal.Removed, households.removeMember(home, bob))
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))
            assertFalse(read("households/$home/removed/$bob").exists())
            assertEquals(setOf(kept), invitesOf(home))
        }

    // trace: M2-46 HH-06.10
    @Test
    fun aRemovedMembersStartGoesOnAtOnceAndTheNoticeFollowsOnceTheServerAnswered() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, again) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            signIn("Ann")
            assertEquals(Removal.Removed, households.removeMember(home, bob))

            signIn("Bob")
            val notices = SelfHealNotices(start, names, on.appScope)
            val seen = notices.pending().take(2).toList()
            assertEquals(listOf(null, HouseholdNotice.Removed("Home")), seen)
            notices.acknowledge()
            assertEquals(Membership.Member(home), households.join(again)) // the clear landed
        }

    // trace: M2-117 HH-06.8
    @Test
    fun aMemberRemovedWhileRunningGetsTheNoticeAtTheCheckAgainAndCanJoinAgain() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, again) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val notices = SelfHealNotices(start, names, on.appScope)
            assertNull(notices.startCheck())
            notices.recheck(householdRefused = true) // a member: the server's answers raise nothing
            assertNull(notices.pending().first())

            signIn("Ann")
            assertEquals(Removal.Removed, households.removeMember(home, bob))
            signIn("Bob")
            notices.recheck(householdRefused = true)
            assertEquals(HouseholdNotice.Removed("Home"), notices.pending().first())
            notices.acknowledge()
            assertEquals(Membership.Member(home), households.join(again))
        }

    // trace: M2-117 HH-06.8
    @Test
    fun aRemovalIsSeenThoughAScreensHouseholdListenerStillShowsTheMembership() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val toBob = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val notices = SelfHealNotices(start, names, on.appScope)
            assertNull(notices.startCheck())
            val screen = details.household(home).stateIn(on.appScope) // an open screen's listener, until the sign-out
            assertTrue(screen.value is HouseholdState.Live)
            notices.recheck(householdRefused = true)
            assertNull(notices.pending().first())

            val member = EmulatorRest.document("households/$home/members/$bob") // removed from another phone
            EmulatorRest.commitAsAdmin(JSONObject().put("delete", member), idempotent = true)
            notices.recheck(householdRefused = true)
            assertTrue(screen.value is HouseholdState.Live) // so the check did not get it from the listener
            assertEquals(HouseholdNotice.Removed("Home"), notices.pending().first())
        }

    @Test
    fun aMarkerLeftByACrashGoesAtTheOwnersNextStartAndARemovalAfterARejoinOverwritesIt() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, again, toCat) = List(3) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))
            signIn("Ann")
            removeMember(home, bob) // the batch alone: the process ended before the marker's delete

            signIn("Cat") // a plain member: their start leaves the marker, which they may not delete
            assertNull(SelfHealNotices(start, names, on.appScope).startCheck())
            assertFalse(start.deleteRemovedMarkers(cat, home))
            signIn("Bob")
            val notices = SelfHealNotices(start, names, on.appScope)
            assertEquals(HouseholdNotice.Removed("Home"), notices.startCheck())
            notices.acknowledge()
            assertEquals(Membership.Member(home), households.join(again))

            signIn("Ann")
            assertTrue(read("households/$home/removed/$bob").exists()) // left by the crash
            assertEquals(Removal.Removed, households.removeMember(home, bob)) // overwrites it, then deletes it
            assertFalse(read("households/$home/removed/$bob").exists())
            assertFalse(read("households/$home/members/$bob").exists())
            removeMember(home, cat) // another crash
            assertTrue(read("households/$home/removed/$cat").exists())
            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Live(ann)), start.read(ann))
            assertNull(SelfHealNotices(start, names, on.appScope).startCheck()) // the owner's next start
            settled() // its marker delete runs after the check (#574)
            assertFalse(read("households/$home/removed/$cat").exists())
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))
        }

    @Test
    fun theOwnersStartDeletesMoreMarkersACrashLeftThanOnePage() =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val codes = List(LEFT_MARKERS) { checkNotNull(households.inviteCode(home)) }
            val gone =
                codes.mapIndexed { i, code ->
                    signIn("Member$i").also { assertEquals(Membership.Member(home), households.join(code)) }
                }
            signIn("Ann")
            for (uid in gone) removeMember(home, uid) // each batch alone: every marker left
            assertTrue(gone.all { read("households/$home/removed/$it").exists() })

            // the owner's next start: two pages
            assertNull(SelfHealNotices(start, names, on.appScope).startCheck())
            settled() // its marker delete runs after the check (#574)
            assertTrue(gone.none { read("households/$home/removed/$it").exists() })
        }

    @Test
    fun aNonOwnersRemovalAndTheOwnersOwnRemovalAreRefusedAndWriteNothing() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))
            val cats = List(OVER_THE_REMOVE_BATCH) { checkNotNull(households.inviteCode(home)) }.toSet()

            signIn("Bob") // a plain member: no page of Cat's invites goes first
            assertEquals(Removal.NotOwner, households.removeMember(home, cat))
            assertEquals(Removal.NotOwner, households.removeMember(home, ann))
            val dan = signIn("Dan") // not a member: the household read is refused
            assertEquals(Removal.NotOwner, households.removeMember(home, cat))

            signIn("Ann")
            assertEquals(Removal.NotRemovable, households.removeMember(home, ann)) // the owner's own removal
            assertEquals(Removal.NotRemovable, households.removeMember(home, dan)) // not a member
            assertEquals(cats, invitesOf(home))
            assertEquals(setOf(ann, bob, cat), members(home).keys)
            for (uid in listOf(ann, bob, cat, dan)) assertFalse(read("households/$home/removed/$uid").exists())
        }

    @Test
    fun aRemovalWhoseInviteQueryIsDeniedReadsAgainAndEndsAsNotOwner() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobs = List(OVER_THE_REMOVE_BATCH) { checkNotNull(households.inviteCode(home)) }.toSet()
            signIn("Ann")
            names.onSave = {
                // between the removal's household read and its invite query: Ann hands the household to Bob (M1-53)
                val db = session.firestore()
                db
                    .batch()
                    .update(db.document("households/$home"), "ownerUid", bob)
                    .update(db.document("households/$home/members/$ann"), "role", "member")
                    .update(db.document("households/$home/members/$bob"), "role", "owner")
                    .commit()
                    .await()
            }

            assertEquals(Removal.NotOwner, households.removeMember(home, bob)) // denied query, then the read again
            assertEquals(setOf(ann, bob), members(home).keys)
            signIn("Bob") // the owner now: only the owner reads markers (PLAN 3.1)
            assertFalse(read("households/$home/removed/$bob").exists())
            assertEquals(bobs, invitesOf(home)) // no page went out
        }

    private companion object {
        /** Over [REMOVE_BATCH_INVITES] and [INVITE_PAGE]: a removal deletes 11 in two pages, then 6 in its batch. */
        const val REMOVED_INVITES = 17

        /** One more invite than the Remove member batch takes, so a removal would delete a page before its batch. */
        const val OVER_THE_REMOVE_BATCH = 7

        /** Over [INVITE_PAGE]: the owner's start deletes the markers a crash left in two pages. */
        const val LEFT_MARKERS = 11
    }
}
