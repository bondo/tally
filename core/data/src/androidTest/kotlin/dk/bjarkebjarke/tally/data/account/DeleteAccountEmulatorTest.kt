package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.list.FirestoreItems
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.data.session.FirebaseAuthentication
import dk.bjarkebjarke.tally.data.session.FirebasePasswordAuthentication
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult
import dk.bjarkebjarke.tally.domain.account.DeleteAccountRun
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.account.DeletionMarkerLocalUserData
import dk.bjarkebjarke.tally.domain.account.DeletionPhone
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.account.RecentSignIn
import dk.bjarkebjarke.tally.domain.household.HouseholdLocalUserData
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-32.3 AUTH-04.1 AUTH-04.2 AUTH-04.3
// trace: M2-24 AUTH-04.1
// trace: M2-49.5.6.1 AUTH-04.4

/**
 * M1-32.3 against the Auth and Firestore emulators (`ui` job) with the project's rules: Delete account (AUTH-04, PLAN
 * 3.1 Account deletion) as [DeleteAccount] runs it over [FirebaseAccountDeletion] and the household classes, with the
 * users and helpers of [HouseholdsEmulatorTest] as the fixture. The recent sign-in is the Google picker's fake token of
 * the signed-in account (the emulator takes any). What is gone is read with the rules off, once nobody is signed in.
 * M2-24 adds the list steps: the own-uid anonymise before the leave, the own lists' delete after it.
 */
@RunWith(AndroidJUnit4::class)
class DeleteAccountEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val picker = Picker()
    private val scope = testScope()
    private val deletion by lazy { FirebaseAccountDeletion(on.auth, on.session) }
    private val marker = Marker()

    /** The dispatcher is a parameter (detekt InjectDispatcher), as in AppDispatchers; the default is the real one. */
    private fun testScope(dispatcher: CoroutineDispatcher = Dispatchers.Default) =
        CoroutineScope(SupervisorJob() + dispatcher)

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        scope.cancel()
        on.tearDown()
    }

    private fun fixture(block: suspend HouseholdsEmulatorTest.() -> Unit) = on.emulatorTest { on.block() }

    @Test
    fun aMemberALastMemberAndNoHouseholdEndWithNoMemberDocNoUsersDocAndNoAuthUser() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobsInvite = checkNotNull(households.inviteCode(home))
            val dan = signIn("Dan") // no household
            val eve = signIn("Eve")
            val eves = member(households.create("Eves")) // the last member of it

            signIn("Dan")
            assertEquals(DeleteAccountRun(DeleteAccountResult.Deleted, true, false), deleteAccount("Dan"))
            assertGone(dan)

            signIn("Bob") // a plain member leaves, with their invites
            assertEquals(DeleteAccountRun(DeleteAccountResult.Deleted, true, false), deleteAccount("Bob"))
            assertGone(bob, paths = listOf("households/$home/members/$bob", "invites/$bobsInvite"))
            signIn("Ann")
            assertEquals(mapOf(ann to listOf("owner", "Ann")), members(home))
            assertEquals(false, read("households/$home")["deleted"])

            signIn("Eve") // the last member: the household is deleted, its cleanup and the clear first
            assertEquals(DeleteAccountRun(DeleteAccountResult.Deleted, true, false), deleteAccount("Eve"))
            assertGone(eve, paths = listOf("households/$eves/members/$eve"))
            assertEquals(
                listOf(true, "", null, eve), // the tombstone keeps no uid but ownerUid (Q1 A, M2-16)
                withoutRules {
                    listOf("deleted", "name", "createdBy", "ownerUid").map { read("households/$eves")[it] }
                },
            )
        }

    /** M2-49.5.6.1 (AUTH-04.4): the run after an accepted code needs no recent sign-in and ends as any run does. */
    @Test
    fun theRunAfterACodeDeletesTheSignedInAccountWithNoSignInAskedForAgain() =
        fixture {
            val dan = signIn("Dan") // no household; the picker is never asked (its answer stays Cancelled)

            assertEquals(DeleteAccountRun(DeleteAccountResult.Deleted, true, false), deleting().afterCode())

            assertGone(dan)
            assertNull(marker.uid())
        }

    /** M2-49.5.6.1 (AUTH-04.4): nothing waits for a code and nobody is signed in: nothing is written or marked. */
    @Test
    fun theRunAfterACodeWithNobodySignedInWritesNothingAndMarksNothing() =
        fixture {
            val dan = signIn("Dan")
            auth.signOut()

            assertEquals(DeleteAccountRun(DeleteAccountResult.Failed, false, false), deleting().afterCode())

            assertTrue(AuthEmulator.accountExists(dan))
            assertNull(marker.uid())
        }

    @Test
    fun anOwnerWithOtherMembersDeletesNothingAndTheAccountStaysWhole() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            signIn("Ann")

            assertEquals(DeleteAccountRun(DeleteAccountResult.TransferFirst, false, false), deleteAccount("Ann"))

            assertTrue(AuthEmulator.accountExists(ann))
            assertEquals(ann, auth.currentUser?.uid)
            assertEquals(home, read("users/$ann")["householdId"])
            assertEquals(mapOf(ann to listOf("owner", "Ann"), bob to listOf("member", "Bob")), members(home))
            assertEquals(false, read("households/$home")["deleted"])
        }

    /** P7 (PLAN 3.1): the soft delete went out and the process ended; run again, no member doc remains. */
    @Test
    fun aCrashAfterTheSoftDeleteRunAgainLeavesNoMemberDocAndNoAccount() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            softDelete(home)
            assertTrue(read("households/$home/members/$ann").exists())

            assertEquals(DeleteAccountRun(DeleteAccountResult.Deleted, true, false), deleteAccount("Ann"))

            assertGone(ann, paths = listOf("households/$home/members/$ann"))
            assertEquals(true, withoutRules { read("households/$home")["deleted"] })
        }

    @Test
    fun aCrashAfterTheAnonymiseThenTheNextStartFinishes() = endsAfterThenTheNextStartFinishes(ANONYMISE)

    @Test
    fun aCrashAfterTheLeaveThenTheNextStartFinishes() = endsAfterThenTheNextStartFinishes(LEAVE)

    @Test
    fun aCrashAfterTheOwnListsDeleteThenTheNextStartFinishes() = endsAfterThenTheNextStartFinishes(OWN_LISTS)

    @Test
    fun aCrashAfterTheUsersDocDeleteThenTheNextStartFinishes() = endsAfterThenTheNextStartFinishes(USERS_DOC)

    /**
     * M2-24, P7 (PLAN 3.1 Account deletion): Bob, a member of Ann's Home with an item on her shared list and two lists
     * of his own (one shared, with an item of Ann's, one private), deletes his account and the process ends right
     * after [step]; the next start's resume (M1-32.4) finishes: no item names Bob, no list of his remains, the account
     * is gone.
     */
    private fun endsAfterThenTheNextStartFinishes(step: String) =
        fixture {
            signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            val annsList = newList(home)
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            val bobsItem = add(annsList)
            val (bobsShared, bobsPrivate) = newList(home) to newList(null)
            signIn("Ann")
            val annsItem = add(bobsShared) // AUTH-04.1: it goes with Bob's list
            signIn("Bob")

            val ended = runCatching { deleteAccount("Bob", EndsAfter(step, deletion, households)) }
            assertTrue("$ended", ended.exceptionOrNull() is ProcessEnd)
            assertEquals(bob, marker.uid())
            assertEquals(DeleteAccountRun(DeleteAccountResult.Deleted, true, false), deleting().resume())

            val bobs = listOf("lists/$bobsShared/items/$annsItem", "lists/$bobsShared", "lists/$bobsPrivate")
            assertGone(bob, listOf("households/$home/members/$bob") + bobs)
            val item = withoutRules { read("lists/$annsList/items/$bobsItem") }
            assertTrue(item.exists()) // the item stays, without Bob's uid
            assertEquals(null to null, item.getString("createdBy") to item.getString("updatedBy"))
        }

    /** P7: the users doc went, the process ended before the Auth user; run again, the doc's delete is a no-op. */
    @Test
    fun aCrashAfterTheUsersDocDeleteRunAgainDeletesTheAuthUser() =
        fixture {
            val cat = signIn("Cat")
            assertTrue(deletion.deleteUserDoc(cat))
            assertFalse(read("users/$cat").exists())

            assertEquals(DeleteAccountRun(DeleteAccountResult.Deleted, true, false), deleteAccount("Cat"))

            assertGone(cat)
        }

    @Test
    fun anotherGoogleAccountIsWrongAccountAndNothingIsWritten() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            signIn("Dan") // an account of its own, whose token the picker then offers
            signIn("Ann")
            picker.answer = GoogleIdToken.Picked(googleToken("Dan"))

            assertEquals(
                DeleteAccountRun(DeleteAccountResult.WrongAccount, false, false),
                deleteAccount("Ann", pick = false),
            )

            assertEquals(ann, auth.currentUser?.uid)
            assertTrue(AuthEmulator.accountExists(ann))
            assertEquals(home, read("users/$ann")["householdId"])
            assertTrue(read("households/$home/members/$ann").exists())
        }

    @Test
    fun theFirebaseCallsAnswerPerTheirContract() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val code = checkNotNull(households.inviteCode(home))
            assertEquals(false, deletion.hasOtherMembers(ann, home))
            val bob = signIn("Bob")
            assertEquals(Membership.Member(home), households.join(code))
            assertEquals(true, deletion.hasOtherMembers(ann, home)) // Bob is a member besides Ann
            signIn("Dan")
            assertNull(deletion.hasOtherMembers(ann, home)) // not a member: the list is refused

            signIn("Ann")
            assertEquals(true, deletion.hasOtherMembers(ann, home))
            assertFalse(deletion.deleteUserDoc(ann)) // householdId still set: the rules deny it
            assertFalse(deletion.deleteUserDoc(bob)) // not the signed-in user's
            assertEquals(home, read("users/$ann")["householdId"])
            assertEquals(DeletionAnswer.Failed, deletion.reauthenticateWithGoogle(""))
            assertEquals(DeletionAnswer.Refused, deletion.reauthenticateWithGoogle(googleToken("Bob")))
            assertEquals(ann, auth.currentUser?.uid)
            assertEquals(DeletionAnswer.Done, deletion.reauthenticateWithGoogle(googleToken("Ann")))

            auth.signOut()
            assertEquals(DeletionAnswer.Failed, deletion.deleteAuthUser())
            assertFalse(deletion.deleteUserDoc(ann))
            assertNull(deletion.hasOtherMembers(ann, home))
        }

    /**
     * R1-01, R2-01: with no connection a plain delete would queue and its await would hang; the transaction fails and
     * queues nothing. The connection is lost for real (a Firestore that reaches no server): `disableNetwork()` leaves
     * a transaction's commit a path to the emulator. A terminated instance (a sign-out's clear()) throws nothing.
     */
    @Test
    fun withNoConnectionOrOnATerminatedInstanceTheUsersDocDeleteAndTheMembersReadFailAndQueueNothing() =
        fixture {
            val ann = signIn("Ann")
            val home = member(households.create("Home"))
            val cat = signIn("Cat") // no household: the rules allow the delete
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val offline = FirebaseEmulator.unreachableFirestore(context)
            val cut = FirebaseAccountDeletion(auth, FirestoreSession { offline })

            assertFalse(cut.deleteUserDoc(cat))
            assertNull(cut.hasOtherMembers(ann, home))
            // A queued plain delete would never finish here: the wait ends at its bound as null (await() is null).
            val drained = withTimeoutOrNull(NOTHING_QUEUED_MS) { offline.waitForPendingWrites().await().let { true } }
            assertEquals(true, drained)
            assertTrue(read("users/$cat").exists()) // only shows the doc is untouched; the emulator is not reached

            session.firestore().terminate().await()
            assertFalse(deletion.deleteUserDoc(cat))
            assertNull(deletion.hasOtherMembers(cat, home))
        }

    /** A new list of the signed-in user's, on the server, shared with [home] when set: its id. */
    private suspend fun HouseholdsEmulatorTest.newList(home: String?): String {
        val lists = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth))
        val id = (lists.create(ListKind.PLAIN, "List") as ListCreation.Created).id
        session.firestore().waitForPendingWrites().await() // share reads the list from the server
        if (home != null) assertEquals(ListSharing.Done, lists.share(id))
        return id
    }

    /** An item the signed-in user adds to [listId]: its id, once sent. */
    private suspend fun HouseholdsEmulatorTest.add(listId: String): String {
        session
            .firestore()
            .document("lists/$listId")
            .get(Source.SERVER)
            .await() // into the copy, as an open list
        val added = FirestoreItems(session, auth).add(listId, ItemFields("Item")) as ItemAdd.Added
        return added.id.also { session.firestore().waitForPendingWrites().await() }
    }

    private suspend fun HouseholdsEmulatorTest.deleteAccount(
        name: String,
        ends: EndsAfter? = null,
        pick: Boolean = true,
    ): DeleteAccountRun {
        if (pick) picker.answer = GoogleIdToken.Picked(googleToken(name))
        return deleting(ends)(RecentSignIn.Google)
    }

    /** Delete account over the emulators; its calls in a process that ends after one of them when [ends] is set. */
    private fun HouseholdsEmulatorTest.deleting(ends: EndsAfter? = null): DeleteAccount {
        val signOut =
            SignOut(
                connectivity = { true },
                // As the app wires it: a sign-out's clear also deletes the deletion marker (M1-32.4).
                userData =
                    DeletionMarkerLocalUserData(
                        HouseholdLocalUserData(session, SelfHealNotices(start, names, appScope)),
                        marker,
                    ),
                authentication = FirebaseAuthentication(auth),
                credentials = picker,
                externalScope = scope,
            )
        return DeleteAccount(
            connectivity = { true },
            start = start,
            households = ends ?: households,
            deletion = ends ?: deletion,
            reauthentication = Reauthentication(FirebasePasswordAuthentication(auth), picker, deletion),
            phone = DeletionPhone(signOut, marker),
        )
    }

    /** Signed out; the Auth user and users doc of [uid] and each of [paths] are gone, read past the rules. */
    private fun HouseholdsEmulatorTest.assertGone(
        uid: String,
        paths: List<String> = emptyList(),
    ) {
        assertNull(auth.currentUser)
        assertFalse(uid, AuthEmulator.accountExists(uid))
        for (path in listOf("users/$uid") + paths) assertFalse(path, EmulatorAdminReads.exists(path))
    }

    /** [read] with allow-all rules, which a test of what is gone needs once nobody is signed in. */
    private suspend fun <T> withoutRules(read: suspend () -> T): T {
        FirebaseEmulator.loadAllowAllRules()
        try {
            return read()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private class Picker : GoogleCredentials {
        var answer: GoogleIdToken = GoogleIdToken.Cancelled

        override suspend fun idToken() = answer

        override suspend fun clearCredentialState() = Unit
    }

    /** [deletion] and [households] in a process that ends right after the call named [step] returns ([ProcessEnd]). */
    private class EndsAfter(
        private val step: String,
        private val deletion: AccountDeletion,
        private val households: Households,
    ) : AccountDeletion by deletion,
        Households by households {
        private suspend fun <T> ends(
            name: String,
            call: suspend () -> T,
        ): T = call().also { if (name == step) throw ProcessEnd() }

        override suspend fun anonymiseOwnItems(
            uid: String,
            householdId: String,
        ) = ends(ANONYMISE) { deletion.anonymiseOwnItems(uid, householdId) }

        override suspend fun leave(householdId: String) = ends(LEAVE) { households.leave(householdId) }

        override suspend fun deleteOwnLists(uid: String) = ends(OWN_LISTS) { deletion.deleteOwnLists(uid) }

        override suspend fun deleteUserDoc(uid: String) = ends(USERS_DOC) { deletion.deleteUserDoc(uid) }
    }

    private class ProcessEnd : RuntimeException("the process ends here")

    /** The deletion marker (M1-32.4) in memory; the app keeps it in app-private preferences. */
    private class Marker : DeletionMarker {
        private var marked: String? = null

        override suspend fun uid() = marked

        override suspend fun save(uid: String) = true.also { marked = uid }

        override suspend fun delete() = true.also { marked = null }
    }

    private companion object {
        const val NOTHING_QUEUED_MS = 3_000L
        const val ANONYMISE = "anonymise"
        const val LEAVE = "leave"
        const val OWN_LISTS = "deleteOwnLists"
        const val USERS_DOC = "deleteUserDoc"
    }
}
