package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.After
import org.junit.Assert.assertEquals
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
            repeat(10) { round ->
                with(on) {
                    signIn("Ann")
                    val home = member(households.create("Home$round"))
                    val code = checkNotNull(households.inviteCode(home))
                    val bob = signIn("Bob$round")
                    coroutineScope {
                        val rename = async { profiles.rename("Robert$round") }
                        val join = async { households.join(code) }
                        rename.await()
                        join.await()
                    }
                    val name = read("users/$bob")["name"]
                    val copy = read("households/$home/members/$bob").data?.get("displayName")
                    if (copy != null) assertEquals(name, copy)
                }
            }
        }
}
