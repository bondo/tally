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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M1-31.5 against the Auth and Firestore emulators (`ui` job) with the project's rules: Delete household (PLAN 3.1)
 * over [FirestoreHouseholds], with the users and helpers of [HouseholdsEmulatorTest] as the fixture. A refused deletion
 * stops in the client before any write; the rules' own denials are tested in `firebase/test` (M1-95).
 */
@RunWith(AndroidJUnit4::class)
class DeleteHouseholdEmulatorTest {
    private val on = HouseholdsEmulatorTest()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorTest.() -> Unit) = on.emulatorTest { on.block() }

    @Test
    fun theOwnerDeletesTheHouseholdItsCleanupGoesInPagesThenTheOwnersClearAndTheCopyWithNoHh06() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val (toBob, toCat) = List(2) { checkNotNull(households.createInvite(home)) }
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(toBob))
            checkNotNull(households.createInvite(home)) // a member's invite goes too
            val cat = signIn("Cat")
            assertEquals(Membership.Member(home), households.join(toCat))
            signIn("Ann")
            repeat(INVITE_PAGE) { checkNotNull(households.createInvite(home)) } // 11 in all: two pages
            removeMember(home, cat) // a marker a crash left
            assertEquals(HouseholdNameCopy(home, "Home"), names.copy())

            assertEquals(Deletion.Deleted, households.deleteHousehold(home))
            assertCleanedUp(home) // as the tombstone's owner, who may still list what is under it
            assertNull(read("users/$ann")["householdId"])
            assertNull(names.copy())
            assertEquals(HouseholdFacts.NoHousehold, start.read(ann))
            assertNull(SelfHealNotices(start, names).pending().first()) // no HH-06 state for the owner

            signIn("Bob") // the tombstone, its name cleared; Bob's start raises HH-06 (M1-31.1)
            assertEquals(listOf(true, ""), read("households/$home").let { listOf(it["deleted"], it["name"]) })
            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Tombstone(ann)), start.read(bob))
        }

    @Test
    fun aDeletionByAPlainMemberANonMemberOfATombstoneOrSignedOutIsRefusedAndWritesNothing() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.createInvite(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val kept = checkNotNull(households.createInvite(home))
            assertEquals(Deletion.NotOwner, households.deleteHousehold(home)) // a plain member
            signIn("Dan")
            assertEquals(Deletion.NotOwner, households.deleteHousehold(home)) // not a member: the read is refused

            signIn("Ann") // the owner, but signed out or on the instance a sign-out terminates
            session.firestore().terminate().await() // the first step of a sign-out's clear(), not finished yet
            assertEquals(Deletion.Failed, households.deleteHousehold(home))
            auth.signOut()
            assertEquals(Deletion.Failed, households.deleteHousehold(home))

            signIn("Ann")
            assertEquals(listOf(false, "Home"), read("households/$home").let { listOf(it["deleted"], it["name"]) })
            softDelete(home)
            assertEquals(Deletion.NotOwner, households.deleteHousehold(home)) // a tombstone: M1-31.5.1 resumes it
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob")), members(home))
            assertEquals(setOf(kept), invitesOf(home))
            assertEquals(home, read("users/$ann")["householdId"])
        }

    @Test
    fun aSoftDeleteThatIsDeniedReadsAgainAndEndsAsNotOwner() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.createInvite(home))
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
    private suspend fun HouseholdsEmulatorTest.assertCleanedUp(householdId: String) {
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
