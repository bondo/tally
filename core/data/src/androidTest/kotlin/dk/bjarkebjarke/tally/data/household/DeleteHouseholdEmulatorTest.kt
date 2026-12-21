package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.INVITE_PAGE
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-31.5 HH-06.5

/**
 * M1-31.5 against the Auth and Firestore emulators (`ui` job) with the project's rules: Delete household (PLAN 3.1)
 * over [FirestoreHouseholds], and its cleanup resumed at the tombstone owner's next start over
 * [FirestoreHouseholdStart], with the users and helpers of [HouseholdsEmulatorFixture]. A refused deletion
 * stops in the client before any write; the rules' own denials are tested in `firebase/test` (M1-95).
 */
@RunWith(AndroidJUnit4::class)
class DeleteHouseholdEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    // trace: M2-76
    @Test
    fun theOwnerDeletesTheHouseholdItsCleanupThenTheOwnersClearAndTheCopyGoWithNoHh06() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            checkNotNull(households.inviteCode(home)) // a member's invite goes too
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))
            signIn("Ann")
            repeat(INVITE_PAGE) { checkNotNull(households.inviteCode(home)) } // 11 in all, more than one page
            removeMember(home, cat) // a marker a crash left
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())

            assertEquals(Deletion.Deleted, households.deleteHousehold(home))
            assertCleanedUp(home) // as the tombstone's owner, who may still list what is under it
            assertNull(read("users/$ann")["householdId"])
            assertNull(names.copy())
            assertEquals(HouseholdFacts.NoHousehold, start.read(ann))
            assertNull(SelfHealNotices(start, names, on.appScope).pending().first()) // no HH-06 state for the owner

            signIn("Bob") // the tombstone: name cleared, createdBy null (Q1 A); Bob's start raises HH-06 (M1-31.1)
            val tombstone = read("households/$home")
            assertEquals(
                listOf(true, "", true, null, ann),
                listOf(
                    tombstone["deleted"],
                    tombstone["name"],
                    "createdBy" in tombstone,
                    tombstone["createdBy"],
                    tombstone["ownerUid"],
                ),
            )
            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Tombstone(ann)), start.read(bob))
        }

    @Test
    fun aCrashBeforeTheCleanupEndedResumesAtTheOwnersNextStartWhichClearsWithNoHh06() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.inviteCode(home)) }
            signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))
            signIn("Ann")
            checkNotNull(households.inviteCode(home))
            removeMember(home, cat)
            softDelete(home) // the process ends right after the soft delete
            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Tombstone(ann)), start.read(ann))

            val endsBeforeTheClear = HouseholdsEmulatorFixture.EndsBeforeTheClear(start)
            // resumed, no HH-06 state
            assertNull(SelfHealNotices(endsBeforeTheClear, names, on.appScope).pending().first())
            assertCleanedUp(home)
            assertEquals(home, read("users/$ann")["householdId"]) // kept, and the copy with it
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())
            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Tombstone(ann)), start.read(ann))

            // the next start: the cleanup again, the clear
            assertNull(SelfHealNotices(start, names, on.appScope).pending().first())
            assertNull(read("users/$ann")["householdId"])
            assertNull(names.copy())
            assertEquals(HouseholdFacts.NoHousehold, start.read(ann))
        }

    @Test
    fun aDeletionOrCleanUpByAPlainMemberANonMemberAnotherUidOrSignedOutIsRefusedAndWritesNothing() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val kept = checkNotNull(households.inviteCode(home))
            assertEquals(Deletion.NotOwner, households.deleteHousehold(home)) // a plain member
            assertFalse(start.cleanUpDeleted(bob, home)) // nor may they clean up
            signIn("Dan")
            assertEquals(Deletion.NotOwner, households.deleteHousehold(home)) // not a member: the read is refused

            signIn("Ann")
            val roles = mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob"))
            assertEquals(listOf(false, "Home"), read("households/$home").let { listOf(it["deleted"], it["name"]) })
            assertFalse(start.cleanUpDeleted(ann.reversed(), home)) // only the signed-in user's
            softDelete(home)
            assertEquals(Deletion.NotOwner, households.deleteHousehold(home)) // a tombstone: the start resumes it
            signIn("Bob")
            assertFalse(start.cleanUpDeleted(bob, home)) // under the tombstone only its owner cleans up
            signIn("Ann")
            session.firestore().terminate().await() // the first step of a sign-out's clear(), not finished yet
            assertEquals(Deletion.Failed, households.deleteHousehold(home))
            assertFalse(start.cleanUpDeleted(ann, home))
            auth.signOut()
            assertEquals(Deletion.Failed, households.deleteHousehold(home))
            assertFalse(start.cleanUpDeleted(ann, home))

            signIn("Ann")
            assertEquals(roles, members(home))
            assertEquals(setOf(kept), invitesOf(home))
            assertEquals(home, read("users/$ann")["householdId"])
        }

    @Test
    fun aSoftDeleteThatIsDeniedReadsAgainAndEndsAsNotOwner() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            signIn("Ann")
            names.onSave = {
                // between the deletion's household read and its soft delete: Ann hands it to Bob on another device
                val db = session.firestore()
                db
                    .batch()
                    .update(db.document("households/$home"), "ownerUid", bob)
                    .update(db.document("households/$home/members/$ann"), "role", "member")
                    .update(db.document("households/$home/members/$bob"), "role", "owner")
                    .commit()
                    .await()
            }

            assertEquals(Deletion.NotOwner, households.deleteHousehold(home)) // denied update, then the read
            val household = read("households/$home")
            assertEquals(
                listOf(false, "Home", bob),
                listOf(household["deleted"], household["name"], household["ownerUid"]),
            )
            assertEquals(home, read("users/$ann")["householdId"])
        }

    /** Nothing is left under [householdId]: no invite, removed marker or member, as its signed-in owner lists them. */
    private suspend fun HouseholdsEmulatorFixture.assertCleanedUp(householdId: String) {
        assertEquals(emptySet<String>(), invitesOf(householdId))
        val removed =
            session
                .firestore()
                .collection("households/$householdId/removed")
                .get(Source.SERVER)
                .await()
        assertEquals(0, removed.size())
        assertEquals(emptyMap<String, List<Any?>>(), members(householdId))
    }
}
