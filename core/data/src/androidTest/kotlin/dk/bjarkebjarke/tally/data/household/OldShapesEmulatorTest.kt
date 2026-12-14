package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.account.FirestoreNameState
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.Leaving
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * M2-60 (M2.md F14) against the Auth and Firestore emulators (`ui` job) with the project's rules: each shape of
 * [OldShape] is seeded past the rules, today's readers give the expected state, and the first write today's
 * app makes on it is allowed by today's rules. The signed-in users are those of [HouseholdsEmulatorTest]; a shape's
 * uids are theirs.
 */
@RunWith(AndroidJUnit4::class)
class OldShapesEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val profiles by lazy { FirestoreProfileRepository(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorTest.() -> Unit) = on.emulatorTest { on.block() }

    private fun hid() = "old-${UUID.randomUUID()}"

    @Test
    fun aHouseholdWithoutTheCapKeysReadsLiveAndTakesTheFirstInviteWithTheWindowOpened() =
        fixture {
            val ann = signIn("Ann")
            val home = hid()
            noCapKeys(home, ann).seed()

            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Live(ann)), start.read(ann))
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))

            val code = checkNotNull(households.inviteCode(home)) // the first invite: the rules' missing-window branch
            val doc = read("households/$home")
            assertEquals(1L, doc.getLong("invitesInWindow"))
            assertEquals(Invites.countedInvite(code), doc.getString("countedInvite"))
            assertTrue(doc.contains("inviteWindow"))
        }

    @Test
    fun aMemberOfAHouseholdWithoutTheCapKeysRenamesAndLeaves() =
        fixture {
            val ann = signIn("Ann")
            val home = hid()
            noCapKeys(home, ann).seed()
            val invite = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(home, member(households.join(invite)))

            assertEquals(Renaming.Renamed, profiles.rename("Robert"))
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Robert")), members(home))
            assertEquals(Leaving.Left, households.leave(home))
        }

    @Test
    fun aTombstoneThatKeepsItsCreatorReadsAsGoneAndTheMembersStartHealsIt() =
        fixture {
            val owner = signIn("Ann")
            val bob = signIn("Bob")
            val home = hid()
            tombstoneKeepingCreator(home, owner, bob).seed()

            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Tombstone(owner)), start.read(bob))
            assertTrue(start.deleteOwnMember(bob, home))
            assertTrue(start.clear(bob))
            assertEquals(HouseholdFacts.NoHousehold, start.read(bob))
        }

    @Test
    fun aUsersDocWithoutANameShowsTheNameGateAndASavedNameOpensIt() =
        fixture {
            val ann = signIn("Ann", nameSaved = false)
            val home = hid()
            userWithoutName(home, ann).seed()
            val gate = FirestoreNameState(session, auth)

            assertEquals(false, gate.saved().first())
            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Live(ann)), start.read(ann))
            assertEquals(Renaming.Renamed, profiles.rename("Ann"))
            assertEquals(true, gate.saved().first { it })
        }

    @Test
    fun aRemovedMemberWithAMarkerAndAStaleHouseholdIdReadsAsNotAMember() =
        fixture {
            val owner = signIn("Ann")
            val bob = signIn("Bob")
            val home = hid()
            removedMarker(home, owner, bob).seed()

            assertEquals(HouseholdFacts.InHousehold(home, false, HouseholdDoc.Refused), start.read(bob))
            assertTrue(start.clear(bob))
            assertEquals(HouseholdFacts.NoHousehold, start.read(bob))
        }

    @Test
    fun aHouseholdFieldOfTheWrongTypeReadsAsTheDefinedErrorNeverACrash() =
        fixture {
            val ann = signIn("Ann")
            val home = hid()
            wrongTypeDeleted(home, ann).seed()

            assertNull(start.read(ann)) // the reader's failed read, not a ClassCastException
            assertEquals(HouseholdState.Failed, FirestoreHouseholdDetails(session, auth, names).household(home).first())
        }

    @Test
    fun everyCatalogueShapeListsItsDocsAndHasAUniqueId() {
        val shapes =
            listOf(
                noCapKeys("h", "a"),
                tombstoneKeepingCreator("h", "a", "b"),
                userWithoutName("h", "a"),
                removedMarker("h", "a", "b"),
                wrongTypeDeleted("h", "a"),
            )
        assertEquals(shapes.size, shapes.map { it.id }.toSet().size)
        assertTrue(shapes.all { it.docs.isNotEmpty() && it.since.isNotBlank() })
    }
}
