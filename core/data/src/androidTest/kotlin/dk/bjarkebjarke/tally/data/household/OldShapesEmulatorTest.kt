package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.account.FirestoreNameState
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.data.list.FirestoreArchivedLists
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.list.FirestorePinnedLists
import dk.bjarkebjarke.tally.data.shape.HistoryPayloads
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.OrderPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Transfer
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.Pinning
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID

/**
 * M2-60 (M2.md F14) against the Auth and Firestore emulators (`ui` job) with the project's rules: each shape of
 * [OldShape] is seeded past the rules, today's readers give the expected state, and the first write today's
 * app makes on it is allowed by today's rules. The signed-in users are those of [HouseholdsEmulatorFixture]; a shape's
 * uids are theirs.
 */
@RunWith(AndroidJUnit4::class)
class OldShapesEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val profiles by lazy { FirestoreProfileRepository(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend HouseholdsEmulatorFixture.() -> Unit) = on.emulatorTest { on.block() }

    /** A Firestore auto-id's shape: 20 letters and digits, which an invite code's pattern requires. */
    private fun hid() =
        "old" +
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .take(17)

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

    // trace: M2-347 HH-06.3
    @Test
    fun aHandedOverHouseholdThatKeepsItsCreatorReadsLiveAndTheNextHandOverEmptiesIt() =
        fixture {
            val former = signIn("Cat")
            val bob = signIn("Bob")
            val ann = signIn("Ann")
            val home = hid()
            handedOverKeepingCreator(home, ann, former, bob).seed()

            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Live(ann)), start.read(ann))
            assertEquals(Transfer.Transferred, households.transferOwnership(home, bob))
            val handed = read("households/$home")
            assertEquals(bob, handed["ownerUid"])
            assertTrue(handed.contains("createdBy"))
            assertNull(handed["createdBy"])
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
    fun aHouseholdFieldOfTheWrongTypeIsRefusedByTheRulesAndReadsAsRefusedNeverACrash() =
        fixture {
            val ann = signIn("Ann")
            val home = hid()
            wrongTypeDeleted(home, ann).seed()

            assertEquals(HouseholdFacts.InHousehold(home, true, HouseholdDoc.Refused), start.read(ann))
        }

    @Test
    fun aReadableHouseholdFieldOfTheWrongTypeReadsAsTheFailedStateNeverACrash() =
        fixture {
            val ann = signIn("Ann")
            val home = hid()
            wrongTypeName(home, ann).seed()

            assertNull(start.read(ann)) // the failed household read
            val details = FirestoreHouseholdDetails(session, auth, names)
            assertEquals(HouseholdState.Failed, details.household(home).first())
        }

    @Test
    fun aUsersDocFieldOfTheWrongTypeReadsAsNoNameAndNoHouseholdNeverACrash() =
        fixture {
            val ann = signIn("Ann")
            val home = hid()
            wrongTypeUser(home, ann).seed()

            assertEquals(HouseholdFacts.NoHousehold, start.read(ann)) // `householdId` is a number: read as missing
            assertEquals(false, FirestoreNameState(session, auth).saved().first()) // `name` is a number: no name
        }

    // trace: M2-197.1.2
    @Test
    fun aUsersDocWithoutPinnedReadsAsNoPinsAndTakesThePinAndTheUnpin() =
        fixture {
            val ann = signIn("Ann")
            userWithoutPinned(ann).seed()
            val pins = FirestorePinnedLists(session, auth)
            val listId = hid()

            assertEquals(emptySet<String>(), pins.pinned().first())
            assertEquals(Pinning.Sent, pins.pin(listId))
            assertEquals(setOf(listId), pins.pinned().first { it.isNotEmpty() })
            assertEquals(Pinning.Sent, pins.unpin(listId))
            assertEquals(emptySet<String>(), pins.pinned().first { it.isEmpty() })
            session.firestore().waitForPendingWrites().await()
            assertEquals(emptyList<String>(), read("users/$ann")["pinned"])
        }

    // trace: M2-199.1.2.2 LIST-06.4
    @Test
    fun aUsersDocWithoutArchivedReadsAsNoneAndTakesTheArchiveAndTheBringBack() =
        fixture {
            val ann = signIn("Ann")
            val listId = hid()
            userWithoutArchived(ann, listId).seed()
            val archive = FirestoreArchivedLists(session, auth)

            assertEquals(emptySet<String>(), archive.archived().first())
            assertEquals(Archiving.Sent, archive.archive(listId))
            assertEquals(setOf(listId), archive.archived().first { it.isNotEmpty() })
            assertEquals(Archiving.Sent, archive.unarchive(listId))
            assertEquals(emptySet<String>(), archive.archived().first { it.isEmpty() })
            session.firestore().waitForPendingWrites().await()
            assertEquals(emptyList<String>(), read("users/$ann")["archived"])
            assertEquals(emptyList<String>(), read("users/$ann")["pinned"])
        }

    // trace: M2-270.6
    @Test
    fun aListWithoutASortOpensAndTakesTheStartOfMyOrderTheMovesAndTodaysOrder() =
        fixture {
            val ann = signIn("Ann")
            val listId = hid()
            val one = hid()
            val two = "2" + hid().drop(1) // a digit first: a move names the id in a field path
            listWithoutSort(listId, ann, one, two).seed()
            val open = FirestoreItems(session, auth).open(listId).first { it != OpenList.Loading }
            assertEquals(setOf(one, two), (open as OpenList.Open).items.map { it.id }.toSet())

            val db = session.firestore()
            val list = db.document("lists/$listId")
            val order = db.document("lists/$listId/order/hand")
            db
                .batch()
                .set(order, OrderPayloads.start(listOf(two, one)).toFirestore())
                .update(list, ListPayloads.sort("HAND").toFirestore())
                .commit()
                .await()
            assertEquals(listOf("HAND"), fields(list.path, "sort"))
            assertEquals(listOf(two + one, emptyMap<String, Any>()), fields(order.path, "start", "placed"))

            // Each move leaves the places it does not name.
            order.update(OrderPayloads.move(mapOf(two to "G")).toFirestore()).await()
            order.update(OrderPayloads.move(mapOf(one to "V")).toFirestore()).await()
            assertEquals(mapOf(two to "G", one to "V"), read(order.path)["placed"])
            order.update(OrderPayloads.move(mapOf(two to "W"), takeOut = setOf(one)).toFirestore()).await()
            assertEquals(mapOf(two to "W"), read(order.path)["placed"])
            order.update(OrderPayloads.move(emptyMap(), takeOut = setOf(two)).toFirestore()).await()
            list.update(ListPayloads.sort("KIND").toFirestore()).await()
            assertEquals(listOf("KIND"), fields(list.path, "sort"))
            assertEquals(listOf(two + one, emptyMap<String, Any>()), fields(order.path, "start", "placed"))
        }

    // trace: M3-15.3.2
    @Test
    fun aListWithoutAHistoryOpensAndTakesItsStartALogAndATickWithItsEntry() =
        fixture {
            val ann = signIn("Ann")
            val listId = hid()
            val milk = hid()
            listWithoutHistory(listId, ann, milk).seed()

            suspend fun haves() =
                FirestoreItems(session, auth)
                    .open(listId)
                    .first { it != OpenList.Loading }
                    .let { list -> (list as OpenList.Open).items.associate { it.id to it.have } }
            assertEquals(mapOf(milk to false), haves())

            // Three writes, in the order M3-15.1 sends them (M3.md H7).
            val db = session.firestore()
            val list = db.document("lists/$listId")
            assertEquals(listOf(null), fields(list.path, "historyFrom"))
            list.update(ListPayloads.historyStarted().toFirestore()).await()
            val log = list.collection("history").document()
            log.set(HistoryPayloads.log(ann).toFirestore()).await()
            val item = db.document("lists/$listId/items/$milk")
            val entry = log.collection("changes").document()
            val seen = Instant.ofEpochMilli(checkNotNull(read(item.path).getDate("updatedAt")).time)
            val tick = ItemBatch(ItemChange.SetHave(milk, true), ItemWrite.Update, 0, 1)
            db
                .batch()
                .update(item, (ItemPayloads.have(true) + ItemPayloads.stamp(ann)).toFirestore())
                .update(list, ItemPayloads.counts(tick, milk).toFirestore())
                .set(entry, HistoryPayloads.entry(milk, HistoryChange.SetHave(true), "Milk", seen).toFirestore())
                .commit()
                .await()

            assertEquals(mapOf(milk to true), haves())
            val started = read(list.path)
            assertEquals(1L, started["haveCount"])
            val mine = read(log.path)
            assertEquals(ann, mine["uid"])
            assertTrue(checkNotNull(mine.getDate("since")) >= checkNotNull(started.getDate("historyFrom")))
            assertEquals(
                listOf(milk, mapOf("have" to false), mapOf("have" to true), "Milk"),
                fields(entry.path, "item", "before", "after", "name"),
            )
            // One batch, one time, and what the phone had seen before it.
            val stored = read(entry.path)
            assertEquals(read(item.path)["updatedAt"], stored["at"])
            assertEquals(seen.toEpochMilli(), stored.getDate("base")?.time)
        }

    @Test
    fun everyCatalogueShapeListsItsDocsAndHasAUniqueId() {
        val shapes =
            listOf(
                noCapKeys("h", "a"),
                tombstoneKeepingCreator("h", "a", "b"),
                handedOverKeepingCreator("h", "a", "b", "c"),
                userWithoutName("h", "a"),
                removedMarker("h", "a", "b"),
                wrongTypeDeleted("h", "a"),
                wrongTypeUser("h", "a"),
                wrongTypeName("h", "a"),
                userWithoutPinned("a"),
                userWithoutArchived("a", "b"),
                listWithoutSort("l", "a", "i"),
                listWithoutHistory("l", "a", "i"),
            )
        assertEquals(shapes.size, shapes.map { it.id }.toSet().size)
        assertTrue(shapes.all { it.docs.isNotEmpty() && it.since.isNotBlank() })
    }
}
