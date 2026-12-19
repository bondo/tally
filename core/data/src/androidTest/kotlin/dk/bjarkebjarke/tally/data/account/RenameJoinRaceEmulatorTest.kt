package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.household.Membership
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-39.5 AUTH-12.4

/** #604: a rename racing the same user's join never leaves the member doc's `displayName` behind the users doc. */
@RunWith(AndroidJUnit4::class)
class RenameJoinRaceEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val profiles by lazy { FirestoreProfileRepository(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun theMemberCopyEqualsTheUsersNameAfterEveryRaceOfARenameAndAJoin() =
        on.emulatorTest {
            repeat(ROUNDS) { round ->
                with(on) {
                    signIn("Ann$round") // a new owner each round: the fixture keeps one account per name
                    val home = member(households.create("Home$round"))
                    val code = checkNotNull(households.inviteCode(home))
                    val bob = signIn("Bob$round")
                    val (renamed, joined) =
                        coroutineScope {
                            val rename = async { profiles.rename("Robert$round") }
                            val join = async { households.join(code) }
                            rename.await() to join.await()
                        }
                    assertEquals(Renaming.Renamed, renamed)
                    assertEquals(Membership.Member(home), joined)
                    val copy = read("households/$home/members/$bob")
                    assertTrue("round $round: no member doc", copy.exists())
                    assertEquals("round $round", read("users/$bob")["name"], copy["displayName"])
                }
            }
        }

    private companion object {
        const val ROUNDS = 10
    }
}
