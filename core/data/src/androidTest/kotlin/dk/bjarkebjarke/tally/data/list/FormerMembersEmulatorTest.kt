package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Year
import java.time.ZoneOffset

// trace: M2-25 HH-05.3

/**
 * M2-25, M2-25.1 and M2-25.2 against the Auth and Firestore emulators (`ui` job) with the project's rules:
 * [FirestoreFormerMembers] nulls the uids of former members on a list's items (M2.md L6, Q1 A; PLAN 3.1 Items, 3.2)
 * after a removal, a leave and a stop sharing, and keeps a current member's and the creator's; the members come from
 * the server, never the phone's copy, and are not read when no uid is anyone's but the creator's and the caller's
 * (PLAN 3.3); a page that fails because an item changed or went in between is read again and sent once more, three
 * in a row at most; an open list runs it on its first state read from the server, never on one from the copy alone, nor
 * on a list that is read-only for this version (M2-377).
 * Ann owns the household Home, which Bob, Cat and Dan join, and her list is shared with it; the users are
 * [HouseholdsEmulatorTest]'s.
 */
@RunWith(AndroidJUnit4::class)
class FormerMembersEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private val uid = mutableMapOf<String, String>()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's household with Bob, Cat and Dan as members, and Ann's list shared with it: the two ids. */
    private suspend fun home(): Pair<String, String> {
        uid["Ann"] = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val codes = List(3) { checkNotNull(on.households.inviteCode(home)) }
        val listId = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        synced()
        seed("lists/$listId", mapOf("sharedWith" to home))
        for ((name, code) in listOf("Bob", "Cat", "Dan").zip(codes)) {
            uid[name] = on.signIn(name)
            assertEquals(Membership.Member(home), on.households.join(code))
        }
        return home to listId
    }

    /** Updates [path] to [fields], or deletes it when null, with the rules off: another flow's or phone's write. */
    private suspend fun seed(
        path: String,
        fields: Map<String, Any?>?,
    ) = rulesOff { (fields?.let { db.document(path).update(it) } ?: db.document(path).delete()).await() }

    /** [block] with the rules off. */
    private suspend fun <T> rulesOff(block: suspend () -> T): T {
        FirebaseEmulator.loadAllowAllRules()
        try {
            return block()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** Signs [name] in and adds [names] to [listId] (in the copy, as an open list holds it): their ids, once sent. */
    private suspend fun add(
        name: String,
        listId: String,
        vararg names: String,
    ): List<String> {
        on.signIn(name)
        on.read("lists/$listId")
        return names.map { (items.add(listId, ItemFields(it)) as ItemAdd.Added).id }.also { synced() }
    }

    /** Ticks [id] as the signed-in user, so its `updatedBy` is theirs. */
    private suspend fun tick(
        listId: String,
        id: String,
    ) {
        on.read("lists/$listId")
        val item = checkNotNull(item(on.read("lists/$listId/items/$id")))
        assertEquals(ItemSave.Saved, items.save(listId, item, ItemFields(item.name), true))
        synced()
    }

    private val db get() = on.session.firestore()

    private suspend fun itemsOf(listId: String) = db.collection("lists/$listId/items").get(Source.SERVER).await()

    /** [listId]'s list and items as the signed-in user reads them from the server: the open list's first snapshot. */
    private suspend fun read(listId: String): Pair<TallyList, List<ListItem>> =
        checkNotNull(ListDocs.toList(on.read("lists/$listId"))) to itemsOf(listId).mapNotNull(::item)

    /** Anonymises [read] as the signed-in user; the server reads' paths go to [reads], [beforePage] as its hook's. */
    private suspend fun anonymise(
        read: Pair<TallyList, List<ListItem>>,
        reads: MutableList<String> = mutableListOf(),
        beforePage: suspend (List<String>) -> Unit = {},
    ) = withTimeout(WAIT_MS) {
        FirestoreFormerMembers(on.session, on.auth, { reads += it }, beforePage).anonymise(read.first, read.second)
    }

    /** Each item's `createdBy` and `updatedBy` on the server, by id. */
    private suspend fun stored(listId: String): Map<String, List<String?>> =
        itemsOf(listId).associate { it.id to listOf(it.getString("createdBy"), it.getString("updatedBy")) }

    private suspend fun synced() = db.waitForPendingWrites().await()

    /** [block] with [listId] open through [via] as the signed-in user, as the screen holds it; [shown] its states. */
    private suspend fun <T> opened(
        listId: String,
        via: Items = items,
        block: suspend (shown: MutableStateFlow<OpenList>) -> T,
    ): T =
        coroutineScope {
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val collector = launch { via.open(listId).collect { shown.value = it } }
            try {
                withTimeout(WAIT_MS) { shown.first { it is OpenList.Open } }
                block(shown)
            } finally {
                collector.cancel()
            }
        }

    /** Each item's `createdBy` and `updatedBy` as [state] shows them, by id; null when it is not Open. */
    private fun uids(state: OpenList): Map<String, List<String?>>? =
        (state as? OpenList.Open)?.items?.associate { it.id to listOf(it.createdBy, it.updatedBy) }

    private fun names(state: OpenList): List<String>? = (state as? OpenList.Open)?.items?.map { it.name }

    // trace: M2-76
    @Test
    fun aRemovedMembersAndALeaversUidsGoAndACurrentMembersAndTheCreatorsStay() =
        on.emulatorTest {
            val (home, listId) = home()
            val (a1) = add("Ann", listId, "A1")
            val bobs = add("Bob", listId, "B1", "B2", "B3", "B4") // with C1 and D1: more than a page of 3
            val (d1) = add("Dan", listId, "D1")
            tick(listId, bobs[0])
            val (c1) = add("Cat", listId, "C1")
            tick(listId, d1)
            on.signIn("Ann")
            val before = on.read("lists/$listId/items/${bobs[0]}").getTimestamp("updatedAt")
            on.removeMember(home, uid.getValue("Bob"))
            on.signIn("Cat")
            assertEquals(Leaving.Left, on.households.leave(home))

            on.signIn("Ann") // the creator: Dan's uids stay only because the members read holds him
            val reads = mutableListOf<String>()
            anonymise(read(listId), reads)
            synced()
            assertEquals(listOf("households/$home/members"), reads) // once, and no read again: no page failed
            val (ann, dan) = listOf(uid.getValue("Ann"), uid.getValue("Dan"))
            val expected =
                mapOf(
                    a1 to listOf(ann, ann), // the creator's
                    bobs[0] to listOf(null, dan), // a removed member's, ticked by a current one
                    c1 to listOf(null, null), // a leaver's
                    d1 to listOf(dan, null), // a current member's, ticked by the leaver
                ) + bobs.drop(1).associateWith { listOf(null, null) }
            assertEquals(expected, stored(listId))
            // updatedAt stays, so the anonymise never wins over an edit (PLAN 3.2)
            assertEquals(before, on.read("lists/$listId/items/${bobs[0]}").getTimestamp("updatedAt"))
        }

    @Test
    fun afterAStopSharingEveryUidButTheCreatorsGoesAlsoACurrentHouseholdMembers() =
        on.emulatorTest {
            val (_, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            val (a1) = add("Ann", listId, "A1")
            tick(listId, b1)
            seed("lists/$listId", mapOf("sharedWith" to null))
            anonymise(read(listId))
            synced()
            val ann = uid.getValue("Ann")
            assertEquals(mapOf(a1 to listOf(ann, ann), b1 to listOf(null, ann)), stored(listId)) // Bob is in Home
        }

    @Test
    fun aMemberWhoIsNotTheCreatorKeepsTheirOwnUidsWhereOnlyTheyAndTheCreatorWrote() =
        on.emulatorTest {
            val (_, listId) = home()
            val (d1) = add("Dan", listId, "D1")
            val (a1) = add("Ann", listId, "A1")
            tick(listId, d1)
            on.signIn("Dan") // no members read (R2-01): only the caller's own uid keeps Dan's off the pages
            val reads = mutableListOf<String>()
            anonymise(read(listId), reads)
            synced()
            assertEquals(emptyList<String>(), reads) // #849: no server read at all (PLAN 3.3)
            val (ann, dan) = listOf(uid.getValue("Ann"), uid.getValue("Dan"))
            assertEquals(mapOf(d1 to listOf(dan, ann), a1 to listOf(ann, ann)), stored(listId))
        }

    @Test
    fun theMembersComeFromTheServerSoOfflineNothingIsNulled() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val read = read(listId)
            on.members(home) // the copy holds the members, without Bob
            db.disableNetwork().await()
            val reads = mutableListOf<String>()
            anonymise(read, reads)
            db.enableNetwork().await()
            synced()
            assertEquals(mapOf(b1 to List(2) { uid.getValue("Bob") }), stored(listId))
            assertEquals(listOf("households/$home/members"), reads) // a failed members read ends it: no read again
        }

    @Test
    fun aPageTheRulesDenyBecauseAnItemChangedAfterTheReadIsReadAgainAndSentOnce() =
        on.emulatorTest {
            val (home, listId) = home()
            val bobs = add("Bob", listId, "B1", "B2", "B3", "B4") // two pages
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val read = read(listId)
            val dan = uid.getValue("Dan")
            // Dan's edit elsewhere, after the read, of the item the first page holds: the pages follow the read's
            // order, which is the auto-ids' and not the adds' (R1-01)
            val changed = read.second.first().id
            seed("lists/$listId/items/$changed", mapOf("name" to "Dune", "updatedBy" to dan))
            val pages = mutableListOf<List<String>>()
            val reads = mutableListOf<String>()
            anonymise(read, reads) { pages += it } // the first page nulls updatedBy too: denied, as Dan is a member
            synced()
            val expected = bobs.associateWith { listOf<String?>(null, null) } + (changed to listOf(null, dan))
            assertEquals(expected, stored(listId)) // read again: Dan's updatedBy stays, Bob's createdBy goes
            assertEquals("Dune", on.read("lists/$listId/items/$changed").getString("name")) // the edit stays
            // the read again is one transaction: the list doc, the denied page's items and its former uids' member
            // docs, never a query, which the open list's own listeners would answer with their view (R2-01)
            val members = "households/$home/members"
            val again = listOf("lists/$listId") + read.second.take(3).map { "lists/$listId/items/${it.id}" }
            assertEquals(listOf(members) + again + "$members/${uid.getValue("Bob")}", reads)
            assertEquals(listOf(3, 3, 1), pages.map { it.size }) // the denied page, then both pages of the read again
        }

    @Test
    fun aPageThatFailsBecauseAnItemWentAfterTheReadIsReadAgainAndSentOnce() =
        on.emulatorTest {
            val (home, listId) = home()
            add("Bob", listId, "B1", "B2", "B3", "B4") // two pages
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val read = read(listId)
            val gone = read.second.first().id
            seed("lists/$listId/items/$gone", null) // a delete elsewhere: its update() finds no document
            val pages = mutableListOf<List<String>>()
            anonymise(read) { pages += it }
            synced()
            val rest = read.second.map { it.id } - gone
            assertEquals(rest.associateWith { listOf<String?>(null, null) }, stored(listId))
            assertEquals(listOf(read.second.take(3).map { it.id }, rest), pages)
        }

    @Test
    fun aPageDeniedBecauseTheListIsBeingDeletedEndsThePassAfterOneReadAgain() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val pages = mutableListOf<List<String>>()
            val reads = mutableListOf<String>()
            // Delete list starts on another phone just before the page: the rules deny it (!deleting)
            anonymise(read(listId), reads) { page ->
                pages += page
                seed("lists/$listId", mapOf("deleting" to true))
            }
            synced()
            assertEquals(listOf(listOf(b1)), pages) // read again once, then no pass on a deleting list (R1-01)
            val members = "households/$home/members"
            assertEquals(listOf(members, "lists/$listId", "lists/$listId/items/$b1", "$members/${uid["Bob"]}"), reads)
            assertEquals(mapOf(b1 to List(2) { uid.getValue("Bob") }), stored(listId))
        }

    @Test
    fun aPageDeniedBecauseARemovedMemberRejoinedIsReadAgainAndTheirUidsStay() =
        on.emulatorTest {
            val (home, listId) = home()
            add("Bob", listId, "B1", "B2", "B3", "B4") // two pages
            on.signIn("Ann")
            val bob = uid.getValue("Bob")
            val member = "households/$home/members/$bob"
            val bobsDoc = checkNotNull(on.read(member).data)
            on.removeMember(home, bob)
            val pages = mutableListOf<List<String>>()
            // Bob rejoins after the members read, just before the first page: the rules deny it (R3-01)
            anonymise(read(listId)) { page ->
                pages += page
                if (pages.size == 1) rulesOff { db.document(member).set(bobsDoc).await() }
            }
            synced()
            assertEquals(1, pages.size) // the read again finds Bob's member doc: he is current, nothing left to send
            assertEquals(List(4) { listOf(bob, bob) }, stored(listId).values.toList())
        }

    @Test
    fun aReadAgainThatFailsBecauseTheListWentEndsThePassWithoutThrowing() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val pages = mutableListOf<List<String>>()
            val reads = mutableListOf<String>()
            // the list deleted elsewhere just before the page: the page and the read again are denied (R3-01)
            anonymise(read(listId), reads) { page ->
                pages += page
                seed("lists/$listId", null)
            }
            assertEquals(listOf(listOf(b1)), pages)
            val members = "households/$home/members"
            assertEquals(listOf(members, "lists/$listId", "lists/$listId/items/$b1", "$members/${uid["Bob"]}"), reads)
            assertEquals(mapOf(b1 to List(2) { uid.getValue("Bob") }), rulesOff { stored(listId) })
        }

    @Test
    fun aReadAgainThatFindsTheListSharedOtherwiseEndsThePass() =
        on.emulatorTest {
            val (home, listId) = home()
            add("Bob", listId, "B1", "B2") // one page
            on.signIn("Ann")
            val bob = uid.getValue("Bob")
            on.removeMember(home, bob)
            val read = read(listId)
            val (gone, kept) = read.second.map { it.id }
            val pages = mutableListOf<List<String>>()
            // a stop sharing and an item's delete elsewhere, just before the page: its update() of that item fails
            anonymise(read) { page ->
                pages += page
                seed("lists/$listId", mapOf("sharedWith" to null))
                seed("lists/$listId/items/$gone", null)
            }
            synced()
            assertEquals(listOf(listOf(gone, kept)), pages) // no pass on the list read again, shared otherwise (S3-01)
            assertEquals(mapOf(kept to listOf(bob, bob)), stored(listId)) // the next open nulls them
        }

    // trace: M2-377 LIST-01.8
    @Test
    fun aReadAgainThatFindsTheListReadOnlyForThisVersionEndsThePass() =
        on.emulatorTest {
            val (home, listId) = home()
            add("Bob", listId, "B1", "B2") // one page
            on.signIn("Ann")
            val bob = uid.getValue("Bob")
            on.removeMember(home, bob)
            val read = read(listId)
            val (gone, kept) = read.second.map { it.id }
            val pages = mutableListOf<List<String>>()
            // a newer app raises the version and deletes an item just before the page: its update() of that item fails
            anonymise(read) { page ->
                pages += page
                seed("lists/$listId", mapOf("schemaVersion" to ListSchema.KNOWN_VERSION + 1L))
                seed("lists/$listId/items/$gone", null)
            }
            synced()
            assertEquals(listOf(listOf(gone, kept)), pages) // no pass on the list read again
            assertEquals(mapOf(kept to listOf(bob, bob)), stored(listId))
        }

    @Test
    fun aPageThatFailsOnEveryPassEndsAfterThreePasses() =
        on.emulatorTest {
            val (home, listId) = home()
            val bobs = add("Bob", listId, "B1", "B2", "B3", "B4")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val (bob, dan) = listOf(uid.getValue("Bob"), uid.getValue("Dan"))
            val pages = mutableListOf<List<String>>()
            // Dan edits each page's first item just before it is sent: denied on every pass
            anonymise(read(listId)) { page ->
                pages += page
                seed("lists/$listId/items/${page.first()}", mapOf("createdBy" to dan, "updatedBy" to dan))
            }
            synced()
            val changed = pages.map { it.first() }
            assertEquals(3, changed.toSet().size) // three passes, each denied on its first page
            val expected = bobs.associateWith { listOf(bob, bob) } + changed.associateWith { listOf(dan, dan) }
            assertEquals(expected, stored(listId)) // the fourth item was never sent
        }

    @Test
    fun signedOutOrOnTheInstanceASignOutTerminatedThePassEndsWithoutThrowing() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val shared = read(listId)
            seed("lists/$listId", mapOf("sharedWith" to null))
            val private = read(listId)
            seed("lists/$listId", mapOf("sharedWith" to home))
            db.terminate().await()
            val (sharedReads, privateReads, signedOutReads) = List(3) { mutableListOf<String>() }
            anonymise(shared, sharedReads) // the members read fails
            anonymise(private, privateReads) // no members read: the batch fails, ABORTED, which is not benign
            on.signIn("Ann")
            on.auth.signOut()
            anonymise(private, signedOutReads) // nobody signed in: nothing is read or sent
            on.signIn("Ann")
            assertEquals(mapOf(b1 to List(2) { uid.getValue("Bob") }), stored(listId))
            // no read again after a failure that is not benign (R1-01)
            assertEquals(
                listOf(listOf("households/$home/members"), emptyList(), emptyList()),
                listOf(sharedReads, privateReads, signedOutReads),
            )
        }

    @Test
    fun anOpenListNullsARemovedMembersUidsOnItsFirstServerStateAndKeepsACurrentMembers() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            val (d1) = add("Dan", listId, "D1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val dan = uid.getValue("Dan")
            val expected = mapOf(b1 to listOf<String?>(null, null), d1 to listOf(dan, dan))
            opened(listId) { shown -> withTimeout(WAIT_MS) { shown.first { uids(it) == expected } } }
            synced()
            assertEquals(expected, stored(listId))
        }

    @Test
    fun anOpenListRunsTheAnonymiseOncePerOpen() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1, b2) = add("Bob", listId, "B1", "B2")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val reads = mutableListOf<String>()
            val counted =
                FirestoreItems(
                    on.session,
                    on.auth,
                    { Year.now(ZoneOffset.UTC).value },
                    FirestoreFormerMembers(on.session, on.auth, { reads += it }),
                )
            val nulled = listOf<String?>(null, null)
            opened(listId, counted) { shown ->
                withTimeout(WAIT_MS) { shown.first { uids(it) == mapOf(b1 to nulled, b2 to nulled) } }
                // a former uid that arrives later, in another server state of the same open
                seed("lists/$listId/items/$b2", mapOf("updatedBy" to uid.getValue("Bob")))
                withTimeout(WAIT_MS) { shown.first { uids(it)?.get(b2) == listOf(null, uid.getValue("Bob")) } }
                delay(QUIET_MS)
            }
            synced()
            assertEquals(listOf("households/$home/members"), reads) // one anonymise
            assertEquals(mapOf(b1 to nulled, b2 to listOf(null, uid.getValue("Bob"))), stored(listId))
        }

    // trace: M2-377 LIST-01.8
    @Test
    fun anOpenListWithANewerSchemaVersionWritesNothingAndAtTheKnownVersionNullsARemovedMembersUids() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            seed("lists/$listId", mapOf("schemaVersion" to ListSchema.KNOWN_VERSION + 1L))
            val path = "lists/$listId/items/$b1"
            val before = checkNotNull(on.read(path).data) + ("name" to "Dune")
            val reads = mutableListOf<String>()
            val former = FirestoreFormerMembers(on.session, on.auth, { reads += it })
            val nulled = mapOf(b1 to listOf<String?>(null, null))
            opened(listId, FirestoreItems(on.session, on.auth, { Year.now(ZoneOffset.UTC).value }, former)) { shown ->
                // another phone's rename, past this client: only a state read from the server shows it
                val name = JSONObject().put("name", EmulatorRest.document(path)).put("fields", field("name", "Dune"))
                EmulatorRest.commitAsAdmin(JSONObject().put("update", name).put("updateMask", mask("name")))
                val state = withTimeout(WAIT_MS) { shown.first { names(it) == listOf("Dune") } }
                assertEquals(false, (state as OpenList.Open).list.editable)
                delay(QUIET_MS)
                synced()
                assertEquals(before, on.read(path).data)
                assertEquals(emptyList<String>(), reads)

                // editable in the same open: the state that was read-only did not use up its one pass
                seed("lists/$listId", mapOf("schemaVersion" to ListSchema.KNOWN_VERSION.toLong()))
                withTimeout(WAIT_MS) { shown.first { uids(it) == nulled } }
            }
            synced()
            assertEquals(nulled, stored(listId))
            assertEquals(listOf("households/$home/members"), reads)
        }

    @Test
    fun theCallersOwnEditAfterTheReadKeepsItsUpdatedBy() =
        on.emulatorTest {
            val (home, listId) = home()
            add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val read = read(listId)
            val id = read.second.single().id
            // Ann's tick after the read, just before the page: the copy holds her updatedBy
            anonymise(read) { assertEquals(ItemTick.Queued, items.setHave(listId, id, true)) }
            synced()
            assertEquals(mapOf(id to listOf(null, uid.getValue("Ann"))), stored(listId)) // Bob's createdBy goes
            assertEquals(true, on.read("lists/$listId/items/$id").getBoolean("have"))
        }

    @Test
    fun anOpenListsPageDeniedByAnotherPhonesEditIsSentAgainOnAReadPastItsOwnListeners() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val dan = uid.getValue("Dan")
            val edit = JSONObject().put("name", EmulatorRest.document("lists/$listId/items/$b1"))
            val write = JSONObject().put("update", edit.put("fields", JSONObject().put("updatedBy", str(dan))))
            var pages = 0 // Dan's edit on his phone, past this client, just before the first page: denied
            val former =
                FirestoreFormerMembers(on.session, on.auth) {
                    if (pages++ == 0) EmulatorRest.commitAsAdmin(write.put("updateMask", mask("updatedBy")))
                }
            val counted = FirestoreItems(on.session, on.auth, { Year.now(ZoneOffset.UTC).value }, former)
            // the listeners' view can lag the denial (watch and write streams are not ordered), which the emulator
            // cannot force: this runs the app's path, and the read paths above pin the transaction
            opened(listId, counted) { shown ->
                withTimeout(WAIT_MS) { shown.first { uids(it) == mapOf(b1 to listOf(null, dan)) } }
            }
            synced()
            assertEquals(mapOf(b1 to listOf(null, dan)), stored(listId))
            assertEquals(2, pages)
        }

    @Test
    fun anOpenFromTheCopyAloneSendsNothing() =
        on.emulatorTest {
            val (_, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            // private again, so a page would need no server read and be queued offline at once
            seed("lists/$listId", mapOf("sharedWith" to null))
            read(listId) // the copy holds the list and B1
            db.disableNetwork().await()
            opened(listId) { delay(QUIET_MS) }
            db.enableNetwork().await()
            synced()
            assertEquals(mapOf(b1 to List(2) { uid.getValue("Bob") }), stored(listId))
        }

    // trace: M2-396
    @Test
    fun onAFullPhoneNoPageIsSentNothingIsToldOfAndALaterPassWithRoomGoesOn() =
        on.emulatorTest {
            val (home, listId) = home()
            add("Bob", listId, "B1", "B2", "B3", "B4") // two pages
            on.signIn("Ann")
            val bob = uid.getValue("Bob")
            on.removeMember(home, bob)
            val told = mutableListOf<ItemDenial>()
            val listening = launch(start = CoroutineStart.UNDISPATCHED) { items.denials.collect { told += it } }
            val read = read(listId)
            var pages = 0
            val reads = mutableListOf<String>()
            // the space runs out between the pages: the first is sent, the second is not, nor read again
            anonymise(read, reads) { if (++pages == 2) on.sessions.freeSpace = { FreeSpace.LEAST - 1 } }
            synced()
            assertEquals(2, pages)
            assertEquals(listOf("households/$home/members"), reads)
            val nulled = listOf<String?>(null, null)
            val last = read.second.last().id
            val expected = read.second.associate { it.id to nulled }
            assertEquals(expected + (last to listOf(bob, bob)), stored(listId))
            assertEquals(emptyList<ItemDenial>(), told) // the user changed nothing
            listening.cancel()

            on.sessions.freeSpace = { FreeSpace.LEAST }
            opened(listId) { shown -> withTimeout(WAIT_MS) { shown.first { uids(it) == expected } } }
            synced()
            assertEquals(expected, stored(listId))
        }

    // trace: M2-396
    @Test
    fun onAPhoneFullFromTheStartNoMembersAreReadAndNoPageIsSent() =
        on.emulatorTest {
            val (home, listId) = home()
            val (b1) = add("Bob", listId, "B1")
            on.signIn("Ann")
            on.removeMember(home, uid.getValue("Bob"))
            val read = read(listId)
            on.sessions.freeSpace = { FreeSpace.LEAST - 1 }
            val reads = mutableListOf<String>()
            val pages = mutableListOf<List<String>>()
            anonymise(read, reads) { pages += it }
            synced()
            assertEquals(emptyList<String>(), reads) // Firestore stores what it reads, so a read takes space too
            assertEquals(emptyList<List<String>>(), pages)
            assertEquals(mapOf(b1 to List(2) { uid.getValue("Bob") }), stored(listId))
        }

    private companion object {
        fun str(value: String): JSONObject = JSONObject().put("stringValue", value)

        fun field(
            name: String,
            value: String,
        ): JSONObject = JSONObject().put(name, str(value))

        fun mask(vararg fields: String): JSONObject = JSONObject().put("fieldPaths", JSONArray(fields.toList()))

        const val WAIT_MS = 10_000L
        const val QUIET_MS = 1_000L // time for a page to be queued, had the open sent one
    }
}
