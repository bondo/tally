package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholds
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListRows
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-18.1 LIST-01.1 LIST-03.1 SYNC-01.2
// trace: M2-21 VIS-02.1 VIS-02.3 VIS-04.1
// trace: M2-80.1 LIST-01.8

/**
 * M2-18 and M2-21 against the Auth and Firestore emulators (`ui` job) with the project's rules: [FirestoreLists]
 * create, rename, share and stop sharing (PLAN 3.1 Create list, Update list shapes 1 and 2), the overview from its
 * two listeners, unsent changes (M2.md L19) and the documents a screen's queries return (L20), with the users and
 * helpers of [HouseholdsEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class ListsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun fixture(block: suspend () -> Unit) = on.emulatorTest { block() }

    private suspend fun overview(until: (List<TallyList>) -> Boolean): List<TallyList> =
        checkNotNull(withTimeout(WAIT_MS) { lists.overview().first { it != null && until(it.lists) } }).lists

    private suspend fun synced() =
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()

    // trace: M2-76
    @Test
    fun aListIsCreatedPrivateWithCountsZeroAndRenamedByUpdatingOnlyItsNameAndUpdatedAt() =
        fixture {
            val ann = on.signIn("Ann")
            val id = (lists.create(ListKind.COLLECTION, "  Films ") as ListCreation.Created).id
            val created = overview { it.any { list -> list.id == id } }.single()
            assertEquals(
                listOf("Films", ListKind.COLLECTION, ann, null, 0, 0),
                listOf(
                    created.name,
                    created.kind,
                    created.createdBy,
                    created.sharedWith,
                    created.itemCount,
                    created.haveCount,
                ),
            )
            synced() // until then createdAt, a server timestamp, can read as null
            val before = on.read("lists/$id")
            assertEquals(ListSchema.KNOWN_VERSION.toLong(), before.getLong("schemaVersion"))

            assertEquals(ListRename.Renamed, lists.rename(id, " Movies "))
            overview { it.single().name == "Movies" }
            val after = on.read("lists/$id")
            assertEquals(before.getTimestamp("createdAt"), after.getTimestamp("createdAt"))
            assertEquals(listOf("Films", "Movies"), listOf(before.getString("name"), after.getString("name")))
        }

    @Test
    fun aListWithANewerSchemaVersionRefusesRenameShareStopSharingAndDeleteAndAnEqualOneDoesNot() =
        fixture {
            on.signIn("Ann")
            val newer = (lists.create(ListKind.PLAIN, "Newer") as ListCreation.Created).id
            val equal = (lists.create(ListKind.PLAIN, "Equal") as ListCreation.Created).id
            overview { it.size == 2 }
            FirebaseEmulator.loadAllowAllRules() // a newer app's write: seed it past the rules
            try {
                on.session
                    .firestore()
                    .document("lists/$newer")
                    .update("schemaVersion", ListSchema.KNOWN_VERSION + 1L)
                    .await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            val seen = overview { list -> list.any { it.id == newer && !it.editable } }
            assertEquals(listOf(false, true), listOf(newer, equal).map { id -> seen.single { it.id == id }.editable })
            on.session
                .firestore()
                .waitForPendingWrites()
                .await()
            val before = on.read("lists/$newer")

            assertEquals(ListRename.ReadOnly, lists.rename(newer, "Changed"))
            assertEquals(ListSharing.ReadOnly, lists.share(newer))
            assertEquals(ListSharing.ReadOnly, lists.stopSharing(newer))
            assertEquals(ListDeletion.ReadOnly, lists.delete(newer))

            on.session
                .firestore()
                .waitForPendingWrites()
                .await() // a queued write would reach the server now
            val after = on.read("lists/$newer")
            assertEquals(before.data, after.data)
            assertEquals(ListRename.Renamed, lists.rename(equal, "Equal 2")) // an equal version keeps its writes
            assertEquals(ListSharing.NoHousehold, lists.share(equal))
        }

    // trace: M2-80.3 LIST-01.8
    @Test
    fun aListReadFromTheEmulatorWithANewerSchemaVersionIsAReadOnlyRowAndAnEqualOneIsNot() =
        fixture {
            on.signIn("Ann")
            val newer = (lists.create(ListKind.PLAIN, "Newer") as ListCreation.Created).id
            val equal = (lists.create(ListKind.PLAIN, "Equal") as ListCreation.Created).id
            overview { it.size == 2 }
            FirebaseEmulator.loadAllowAllRules() // a newer app's write: seed it past the rules
            try {
                on.session
                    .firestore()
                    .document("lists/$newer")
                    .update("schemaVersion", ListSchema.KNOWN_VERSION + 1L)
                    .await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            val seen = overview { list -> list.any { it.id == newer && !it.editable } }
            val rows = ListRows.of(seen, emptyMap(), "me", emptyMap()).associate { it.id to it.readOnly }
            assertEquals(mapOf(newer to true, equal to false), rows)
        }

    // trace: M2-152
    // trace: M2-269.1 LIST-01.9 LIST-01.10
    @Test
    fun aRefusedQueryWithNothingElseToShowIsNotReadAndWithOwnListsKeepsThem() =
        fixture {
            val uid = on.signIn("Ann")
            // A household Ann is not in: the rules refuse the `sharedWith` query, as after being removed from one.
            val outside =
                object : CurrentMembership {
                    override fun current() = flowOf(CurrentUser(uid, "notAnnsHousehold00"))
                }
            val refused = FirestoreLists(on.session, on.auth, outside)
            assertNull(withTimeout(WAIT_MS) { refused.overview().first { it?.lists.isNullOrEmpty() } })
            val id = (lists.create(ListKind.PLAIN, "Mine") as ListCreation.Created).id
            val shown = withTimeout(WAIT_MS) { refused.overview().first { !it?.lists.isNullOrEmpty() } }!!
            assertEquals(listOf(id), shown.lists.map { it.id })
            assertTrue(shown.partial && shown.householdFailed && shown.answered)
            val whole = checkNotNull(withTimeout(WAIT_MS) { lists.overview().first { it?.answered == true } })
            assertFalse(whole.partial || whole.householdFailed)
            val db = on.session.firestore()
            db.disableNetwork().await()
            val copy = checkNotNull(withTimeout(WAIT_MS) { lists.overview().first() })
            val again = checkNotNull(withTimeout(WAIT_MS) { refused.overview().first() }) // the mark is kept
            db.enableNetwork().await()
            assertTrue(again.partial && !again.householdFailed && again.lists.single().id == id)
            assertFalse(copy.answered)
        }

    // trace: M2-214
    @Test
    fun onTheInstanceASignOutTerminatedTheOverviewIsNotReadWithoutThrowing() =
        fixture {
            val uid = on.signIn("Ann")
            for (household in listOf(null, "annsHousehold0000000")) {
                // The membership answered just before the sign-out closed the connection.
                val member =
                    object : CurrentMembership {
                        override fun current() = flowOf(CurrentUser(uid, household))
                    }
                val late = FirestoreLists(on.session, on.auth, member)
                val db = on.session.firestore()
                db.terminate().await() // the first step of a sign-out's clear()
                assertNull(withTimeout(WAIT_MS) { late.overview().first() })
            }
        }

    // trace: M2-214
    @Test
    fun aRenameWhoseWriteASignOutCameBeforeAndACreateAfterItFailWithoutThrowing() =
        fixture {
            on.signIn("Ann")
            val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            var answer: ListRename? = null
            coroutineScope {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    launch(start = CoroutineStart.UNDISPATCHED) { answer = lists.rename(id, "Movies") }
                    on.session.firestore().terminate() // the read answers on this thread, so after this
                }
            }
            assertEquals(ListRename.Failed, answer)
            assertEquals(ListCreation.InvalidName(NameError.Empty), lists.create(ListKind.PLAIN, " "))
            assertEquals(ListCreation.Failed, lists.create(ListKind.PLAIN, "Films"))
        }

    // trace: M2-152 VIS-04.1
    @Test
    fun aMemberLosingOneSharedListKeepsTheOtherOne() =
        fixture {
            on.signIn("Ann")
            val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
            val kept = (lists.create(ListKind.PLAIN, "Kept") as ListCreation.Created).id
            val gone = (lists.create(ListKind.PLAIN, "Gone") as ListCreation.Created).id
            overview { it.size == 2 } // the phone's copy already has them
            synced() // the server has the lists: a share that overtakes a create is refused
            assertEquals(listOf(ListSharing.Done, ListSharing.Done), listOf(kept, gone).map { lists.share(it) })
            on.signIn("Bob")
            on.households.join(code)
            overview { it.size == 2 }
            on.signIn("Ann")
            assertEquals(ListSharing.Done, lists.stopSharing(gone))
            on.signIn("Bob")
            assertEquals(listOf(kept), overview { it.size == 1 }.map { it.id })
        }

    @Test
    fun anInvalidNameWritesNothing() =
        fixture {
            on.signIn("Ann")
            assertEquals(ListCreation.InvalidName(NameError.Empty), lists.create(ListKind.PLAIN, "  "))
            assertEquals(ListCreation.InvalidName(NameError.TooLong), lists.create(ListKind.PLAIN, "a".repeat(81)))
            val id = (lists.create(ListKind.PLAIN, "Home") as ListCreation.Created).id
            assertEquals(ListRename.InvalidName(NameError.Empty), lists.rename(id, ""))
            assertEquals(listOf("Home"), overview { it.isNotEmpty() }.map { it.name })
        }

    @Test
    fun theOverviewHasOwnListsAndTheHouseholdsSharedOnesWhileInItAndHidesDeletingLists() =
        fixture {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val mine = (lists.create(ListKind.PLAIN, "Mine") as ListCreation.Created).id
            val shared = (lists.create(ListKind.PLAIN, "Shared") as ListCreation.Created).id
            val going = (lists.create(ListKind.PLAIN, "Going") as ListCreation.Created).id
            overview { it.size == 3 }
            FirebaseEmulator.loadAllowAllRules() // the share and delete flows are M2-21's: seed their result
            try {
                on.session
                    .firestore()
                    .document("lists/$shared")
                    .update("sharedWith", home)
                    .await()
                on.session
                    .firestore()
                    .document("lists/$going")
                    .update("deleting", true)
                    .await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            assertEquals(setOf(mine, shared), overview { it.size == 2 }.map { it.id }.toSet())

            on.signIn("Bob")
            on.households.join(code)
            assertEquals(listOf(shared), overview { it.isNotEmpty() }.map { it.id })
        }

    @Test
    fun aListCreatedOfflineShowsAtOnceIsAnUnsentChangeWhileAListenerRunsAndIsSentOnReconnect() =
        fixture {
            on.signIn("Ann")
            val db = on.session.firestore()
            coroutineScope {
                val shown = MutableStateFlow(emptyList<TallyList>())
                val collector = launch { lists.overview().collect { shown.value = it?.lists.orEmpty() } }
                try {
                    db.disableNetwork().await()
                    val id = (lists.create(ListKind.PLAIN, "Offline") as ListCreation.Created).id
                    withTimeout(WAIT_MS) { shown.first { list -> list.any { it.id == id } } }
                    // The listener is still collecting: its snapshot has the write that was not sent (L19).
                    assertTrue(on.session.unsentChangesSeen())
                    db.enableNetwork().await()
                    db.waitForPendingWrites().await()
                    withTimeout(WAIT_MS) { while (on.session.unsentChangesSeen()) delay(POLL_MS) }
                    assertEquals("Offline", on.read("lists/$id").getString("name"))
                } finally {
                    collector.cancel()
                }
            }
        }

    @Test
    fun aListenerThatClosedWithAWritePendingNoLongerCountsOnceAnotherOneSeesItSent() =
        fixture {
            on.signIn("Ann")
            val db = on.session.firestore()
            coroutineScope {
                val first = launch { lists.overview().collect {} }
                try {
                    db.disableNetwork().await()
                    lists.create(ListKind.PLAIN, "Offline")
                    withTimeout(WAIT_MS) { while (!on.session.unsentChangesSeen()) delay(POLL_MS) }
                } finally {
                    first.cancelAndJoin() // the screen closes with the write pending: the flag stays true (L19)
                }
            }
            assertTrue(on.session.unsentChangesSeen())
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            coroutineScope {
                val second = launch { lists.overview().collect {} }
                try {
                    // The reopened overview's snapshot has nothing pending: nothing is unsent any more (R2-01).
                    withTimeout(WAIT_MS) { while (on.session.unsentChangesSeen()) delay(POLL_MS) }
                } finally {
                    second.cancelAndJoin()
                }
            }
            assertFalse(on.session.unsentChangesSeen())
        }

    @Test
    fun aRenameOfAListThatIsNotVisibleOrWithNobodySignedInIsFailed() =
        fixture {
            on.signIn("Ann")
            val annsList = (lists.create(ListKind.PLAIN, "Ann's") as ListCreation.Created).id
            overview { it.isNotEmpty() }
            synced() // a sign-in clears the instance, and an unsent create with it
            assertEquals(ListRename.Failed, lists.rename("noSuchList0000000000", "X"))
            on.signIn("Bob")
            assertEquals(ListRename.Failed, lists.rename(annsList, "Bob's now"))
            on.auth.signOut()
            assertEquals(ListCreation.Failed, lists.create(ListKind.PLAIN, "Nobody"))
            assertEquals(ListRename.Failed, lists.rename(annsList, "Nobody's"))
            on.signIn("Ann")
            assertEquals("Ann's", on.read("lists/$annsList").getString("name"))
        }

    // trace: M2-76

    /**
     * Bob has a phone of his own, which stays signed in: the emulator can answer Ann's stop with an error, though it
     * made it, when it has to tell a listener whose Firestore was just ended (R2-01 of #1803).
     */
    @Test
    fun theCreatorSharesWithTheirHouseholdOnlineAndStopsSharingAndAMembersStopIsRefusedBeforeAnyWrite() =
        fixture {
            on.signIn("Bob") // makes his account
            on.signIn("Ann")
            val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            synced() // the server has the list: a share that overtakes a create is refused
            assertEquals(ListSharing.NoHousehold, lists.share(id))
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val db = on.session.firestore()
            db.disableNetwork().await()
            assertEquals(ListSharing.Failed, lists.share(id)) // needs a connection (SYNC-03): nothing queued
            db.enableNetwork().await()
            assertEquals(ListSharing.Done, lists.stopSharing(id)) // private already (M2-335)
            assertEquals(ListSharing.Done, lists.share(id))
            assertEquals(home, on.read("lists/$id").getString("sharedWith"))
            assertEquals(ListSharing.Failed, lists.share("noSuchList0000000000"))

            val phone2 = SecondPhone(on)
            try {
                phone2.signIn("Bob")
                on.member(FirestoreHouseholds(phone2.session, phone2.auth, on.names).join(code))
                val member = FirestoreCurrentMembership(phone2.session, phone2.auth)
                val bobs = FirestoreLists(phone2.session, phone2.auth, member)
                assertEquals(ListSharing.Failed, bobs.stopSharing(id)) // only the creator (rules: M2-08)
                assertEquals(ListSharing.Done, lists.stopSharing(id))
            } finally {
                phone2.auth.signOut()
            }
            assertNull(on.read("lists/$id").getString("sharedWith"))
        }

    @Test
    fun anOverviewOpenReturnsOneDocumentPerVisibleList() =
        fixture {
            val uid = on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            repeat(2) { lists.create(ListKind.PLAIN, "L$it") }
            overview { it.size == 2 }
            val db = on.session.firestore()
            val own =
                db
                    .collection("lists")
                    .whereEqualTo("createdBy", uid)
                    .get(Source.SERVER)
                    .await()
            val shared =
                db
                    .collection("lists")
                    .whereEqualTo("sharedWith", home)
                    .get(Source.SERVER)
                    .await()
            // Only the documents a query returns are visible to the client; the rules' reads are the estimate's.
            assertEquals(listOf(2, 0), listOf(own.size(), shared.size()))
        }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
