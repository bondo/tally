package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.household.Membership
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-39.3 AUTH-12.4

/**
 * M1-39.3 against the Auth and Firestore emulators (`ui` job) with the project's rules: Edit your name (AUTH-12, P9)
 * through [FirestoreProfileRepository.rename], one batch over `users/{uid}.name` and the own member doc's
 * `displayName`, with the users and helpers of [HouseholdsEmulatorTest] as the fixture.
 */
@RunWith(AndroidJUnit4::class)
class RenameEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val profiles by lazy { FirestoreProfileRepository(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorTest.() -> Unit) = on.emulatorTest { on.block() }

    /** Ann's household Home, with Bob joined; Bob is signed in. */
    private suspend fun HouseholdsEmulatorTest.annAndBobAtHome(): Triple<String, String, String> {
        val ann = signIn("Ann")
        val home = member(households.create("Home"))
        val code = checkNotNull(households.inviteCode(home))
        val bob = signIn("Bob")
        assertEquals(Membership.Member(home), households.join(code))
        return Triple(ann, bob, home)
    }

    private suspend fun HouseholdsEmulatorTest.user(uid: String) = read("users/$uid").data

    // trace: M2-76
    @Test
    fun aMembersRenameSetsTheUsersDocAndTheOwnMemberDocTogether() =
        fixture {
            val (ann, bob, home) = annAndBobAtHome()
            assertEquals(Renaming.Renamed, profiles.rename("Robert"))
            assertEquals(mapOf("householdId" to home, "name" to "Robert"), user(bob))
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Robert")), members(home))

            signIn("Ann") // the owner's own member doc the same way; Bob's stays
            assertEquals(Renaming.Renamed, profiles.rename("Annie"))
            assertEquals(mapOf("householdId" to home, "name" to "Annie"), user(ann))
            assertEquals(mapOf(ann to listOf("owner", "Annie"), bob to listOf("member", "Robert")), members(home))
        }

    @Test
    fun withoutAHouseholdOnlyTheUsersDocIsSet() =
        fixture {
            val ann = signIn("Ann")
            assertEquals(Renaming.Renamed, profiles.rename("Annie"))
            assertEquals(mapOf("householdId" to null, "name" to "Annie"), user(ann))
        }

    @Test
    fun aBlankNameAndOneOf51CodePointsAreRefusedWholeAnd50NonBmpCodePointsAreSaved() =
        fixture {
            val (ann, bob, home) = annAndBobAtHome()
            val fifty = "😀".repeat(50) // 50 code points, 100 UTF-16 units (P4)
            assertEquals(Renaming.Failed, profiles.rename(" "))
            assertEquals(Renaming.Failed, profiles.rename(fifty + "a"))
            assertEquals(mapOf("householdId" to home, "name" to "Bob"), user(bob)) // neither doc changed
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob")), members(home))

            assertEquals(Renaming.Renamed, profiles.rename(fifty))
            assertEquals(mapOf("householdId" to home, "name" to fifty), user(bob))
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", fifty)), members(home))
        }

    @Test
    fun aRemovedMemberRenamesTheUsersDocOnlyAndKeepsTheStaleHouseholdForTheSelfHeal() =
        fixture {
            val (ann, bob, home) = annAndBobAtHome()
            signIn("Ann")
            removeMember(home, bob)
            signIn("Bob")
            assertEquals(Renaming.Renamed, profiles.rename("Robert"))
            assertEquals(mapOf("householdId" to home, "name" to "Robert"), user(bob))
            signIn("Ann")
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))
        }

    @Test
    fun underATombstoneTheBatchIsRefusedWholeAndNeitherDocChanges() =
        fixture {
            val (_, bob, home) = annAndBobAtHome()
            signIn("Ann")
            softDelete(home) // the cleanup has not reached Bob's member doc yet
            signIn("Bob")
            assertEquals(Renaming.Failed, profiles.rename("Robert"))
            assertEquals(mapOf("householdId" to home, "name" to "Bob"), user(bob))
            assertEquals("Bob", read("households/$home/members/$bob")["displayName"]) // the own path, readable
        }

    @Test
    fun offlineTheRenameFailsAndQueuesNothing() =
        fixture {
            val (_, bob, home) = annAndBobAtHome()
            session.firestore().disableNetwork().await()
            assertEquals(Renaming.Failed, profiles.rename("Robert"))
            session.firestore().enableNetwork().await()
            assertTrue(session.awaitPendingWrites())
            assertEquals(mapOf("householdId" to home, "name" to "Bob"), user(bob))
            assertEquals("Bob", read("households/$home/members/$bob")["displayName"])
        }

    @Test
    fun signedOutOrOnATerminatedInstanceTheRenameFailsAndThrowsNothing() =
        fixture {
            val ann = signIn("Ann")
            session.firestore().terminate().await() // a sign-out's clear() under way
            assertEquals(Renaming.Failed, profiles.rename("Annie"))
            check(session.clear())
            auth.signOut()
            assertEquals(Renaming.Failed, profiles.rename("Annie"))
            signIn("Ann")
            assertEquals(mapOf("householdId" to null, "name" to "Ann"), user(ann))
        }
}
