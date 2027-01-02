package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult.Deleted
import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult.Failed
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.WRITE_ATTEMPTS
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Exhaustive
import io.kotest.property.checkAll
import io.kotest.property.exhaustive.collection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException

private const val ME = "me"
private const val OTHER = "other"
private const val HOME = "home"
private val PASSWORD = RecentSignIn.Password("correct horse battery")
private val SIGNED_OUT = listOf("clear", "cleared", "deleteMarker", "signOut", "clearCredentialState")
private val SIGNED_IN = listOf("reauthenticate", "saveMarker")
private val GONE = listOf("deleteOwnLists", "deleteUserDoc", "deleteAuthUser")
private val LIST_STEPS = setOf("anonymise", "deleteOwnLists")
private val DELETED = DeleteAccountRun(Deleted, wrote = true, resumes = false)

private fun nothingWritten(
    result: DeleteAccountResult,
    resumes: Boolean = false,
) = DeleteAccountRun(result, wrote = false, resumes = resumes)

// trace: M1-32 AUTH-04.1 AUTH-04.2 AUTH-04.4
// trace: M2-49.3.3 AUTH-04.4 AUTH-09.3
// trace: M2-24 AUTH-04.1
// trace: M2-133

/** The process ends right after a write; thrown as the only exception the interfaces let through. */
private class Crash : CancellationException("crash")

/**
 * The server of PLAN 3.1 for [ME]: `users/{uid}.householdId`, the household [HOME] with its [owner], [members] and
 * tombstone flag, whether an item on another's list shared with it still [named] [ME], whether [ME] has [ownLists],
 * and the Auth user. A write the rules deny, or one in [refused], is refused; [crashAfter] ends the process right after
 * that write. Every write is appended to [steps] once it is done; a list call with nothing left to do writes nothing,
 * and so does the anonymise once the rules deny it (no longer a member, a tombstone), which then is done, as M2-40's.
 */
private class Server(
    var householdId: String? = HOME,
    var owner: String = OTHER,
    val members: MutableSet<String> = mutableSetOf(ME, OTHER),
    var deleted: Boolean = false,
) : HouseholdStart,
    Households by FakeHouseholds(),
    AccountDeletion {
    val steps = mutableListOf<String>()
    var authUser = true
    var authAnswer = DeletionAnswer.Done
    var reads = true
    var membersRead = true
    var stuck = false
    var disagree = 0 // reads that see the household refused and the own member doc still there (a removal between)
    var transferOnLeave = false
    var deletedElsewhere = false // the last member's other phone deletes the household just before this one does
    var crashAfter: String? = null
    var named = true
    var anonymiseCalls = 0 // every call, a denied one too, which writes nothing (R1-01)
    var ownLists = true
    var historyDays = 0 // runs of the own lists' delete that end with history left for a later day (M3.md H16)
    var refused = emptySet<String>()
    var readCount = 0
    var fullPhone = false

    private fun write(
        name: String,
        allowed: Boolean = true,
        change: () -> Unit = {},
    ): Boolean {
        if (!allowed || name in refused) return false
        change()
        steps += name
        if (crashAfter == name) throw Crash()
        return true
    }

    override fun signedInUid() = ME.takeIf { authUser }

    override suspend fun read(uid: String): HouseholdFacts? {
        readCount++
        val doc =
            when {
                deleted -> HouseholdDoc.Tombstone(owner)
                uid in members && disagree-- <= 0 -> HouseholdDoc.Live(owner)
                else -> HouseholdDoc.Refused
            }
        val facts = householdId?.let { HouseholdFacts.InHousehold(it, uid in members, doc) }
        return (facts ?: HouseholdFacts.NoHousehold).takeIf { reads }
    }

    override suspend fun clear(uid: String) = write("clearHouseholdId", uid !in members) { householdId = null }

    override suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ) = write("deleteOwnMember", deleted) { members -= uid }

    override suspend fun deleteOwnInvites(
        uid: String,
        householdId: String,
    ) = write("deleteInvites", deleted && owner != uid)

    override suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ) = false

    override suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ) = write("cleanUp", deleted && owner == uid) { members.clear() }

    override suspend fun unshareOwnLists(
        uid: String,
        householdId: String,
    ) = write("unshare")

    override suspend fun leave(householdId: String): Leaving =
        when {
            fullPhone -> Leaving.NoRoom
            transferOnLeave -> Leaving.Owner.also { owner = ME }
            householdId != HOME || stuck || deleted || ME !in members -> Leaving.NotMember
            owner == ME -> Leaving.Owner
            write("leave") { leaveHome() } -> Leaving.Left
            else -> Leaving.Failed
        }

    /**
     * As the real one: the soft delete, then the cleanup, the unshare of the own lists, then the clear; a failed
     * cleanup, unshare or clear is still Deleted.
     */
    override suspend fun deleteHousehold(householdId: String): Deletion {
        if (fullPhone) return Deletion.NoRoom
        if (deletedElsewhere) deleted = true
        val softDeleted = householdId == HOME && !deleted && owner == ME && write("softDelete") { deleted = true }
        if (softDeleted && write("cleanUp") { members.clear() } && write("unshare")) {
            write("clearHouseholdId") { this.householdId = null }
        }
        return when {
            softDeleted -> Deletion.Deleted
            deleted || owner != ME -> Deletion.NotOwner
            else -> Deletion.Failed
        }
    }

    private fun leaveHome() {
        members -= ME
        householdId = null
    }

    override suspend fun reauthenticateWithGoogle(idToken: String): DeletionAnswer {
        steps += "reauthenticateWithGoogle"
        return DeletionAnswer.Done
    }

    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ) = (members - uid).isNotEmpty().takeIf { membersRead }

    override suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ): Boolean {
        anonymiseCalls++
        return !named || ME !in members || deleted || write("anonymise") { named = false }
    }

    override suspend fun deleteOwnLists(uid: String): OwnLists =
        when {
            !ownLists -> OwnLists.Gone
            historyDays-- > 0 -> OwnLists.Waiting.also { steps += "deleteHistory" }
            write("deleteOwnLists") { ownLists = false } -> OwnLists.Gone
            else -> OwnLists.Left
        }

    override suspend fun deleteUserDoc(uid: String) = write("deleteUserDoc", householdId == null)

    override suspend fun deleteAuthUser(): DeletionAnswer {
        if (authAnswer != DeletionAnswer.Done) return authAnswer
        return if (write("deleteAuthUser") { authUser = false }) DeletionAnswer.Done else DeletionAnswer.Failed
    }

    fun accountGone() {
        withClue("member doc") { (ME in members) shouldBe false }
        withClue("householdId") { householdId shouldBe null }
        withClue("Auth user") { authUser shouldBe false }
        withClue("users doc") { steps.contains("deleteUserDoc") shouldBe true }
        withClue("own lists") { ownLists shouldBe false }
    }
}

/**
 * Where [ME] starts, by name, each with a users doc, an Auth user, own lists and items on another's list, and the
 * writes before the own lists' delete, in order: a member of the live household anonymises first, while the rules let
 * them; a removed member's and a tombstone's items keep the uid until a member opens the list (Q1 A, M2-25).
 */
private val scenarios: Map<String, Pair<() -> Server, List<String>>> =
    mapOf(
        "a plain member" to ({ Server() } to listOf("anonymise", "leave")),
        "the last member" to
            (
                { Server(owner = ME, members = mutableSetOf(ME)) } to
                    listOf("anonymise", "softDelete", "cleanUp", "unshare", "clearHouseholdId")
            ),
        "no household" to ({ Server(householdId = null, members = mutableSetOf(OTHER)) } to emptyList()),
        "removed" to ({ Server(members = mutableSetOf(OTHER)) } to listOf("unshare", "clearHouseholdId")),
        "the own tombstone" to
            ({ Server(owner = ME, deleted = true) } to listOf("cleanUp", "unshare", "clearHouseholdId")),
        "another's tombstone" to
            ({ Server(deleted = true) } to listOf("unshare", "deleteInvites", "deleteOwnMember", "clearHouseholdId")),
    )

/** One phone over [server]; its fakes and the server share the server's steps. A restart keeps the [marker]. */
private class DeletingPhone(
    val server: Server,
    scope: CoroutineScope,
    online: Boolean = true,
    val marker: FakeDeletionMarker = FakeDeletionMarker(steps = server.steps),
) {
    val steps = server.steps
    val passwords = FakePasswordAuthentication(steps = steps)
    val google = FakeGoogleCredentials(steps = steps)
    val userData = FakeLocalUserData(steps = steps)
    private val connectivity = FakeConnectivity(online)
    val delete =
        DeleteAccount(
            connectivity,
            server,
            server,
            server,
            Reauthentication(passwords, google, server),
            DeletionPhone(
                SignOut(
                    connectivity,
                    DeletionMarkerLocalUserData(userData, marker),
                    FakeAuthentication(steps = steps),
                    google,
                    scope,
                ),
                marker,
            ),
        )
}

/** AUTH-04, M1-32.2: the order of PLAN 3.1 Account deletion over a model of the server, with fakes for the rest. */
class DeleteAccountTest :
    FunSpec({
        test(
            "from every start: the sign-in, the anonymise, the household's writes, the own lists, users/{uid}, " +
                "the Auth user, the sign-out",
        ) {
            runTest {
                scenarios.forEach { (name, start) ->
                    val phone = DeletingPhone(start.first(), backgroundScope)
                    withClue(name) {
                        phone.delete(PASSWORD) shouldBe DELETED
                        phone.steps shouldBe SIGNED_IN + start.second + GONE + SIGNED_OUT
                        phone.server.accountGone()
                        phone.marker.saved shouldBe null
                        // A member of the live household only: removed or under a tombstone, not even a denied call.
                        phone.server.anonymiseCalls shouldBe if ("anonymise" in start.second) 1 else 0
                    }
                }
            }
        }

        test("offline, signed out, no recent sign-in or transfer first: nothing written, and offline nothing asked") {
            runTest {
                val owner = DeletingPhone(Server(owner = ME), backgroundScope)
                owner.delete.check() shouldBe DeleteAccountCheck.TransferFirst
                owner.steps shouldBe emptyList()
                owner.delete(PASSWORD) shouldBe nothingWritten(DeleteAccountResult.TransferFirst)
                owner.steps shouldBe SIGNED_IN + "deleteMarker"
                owner.marker.saved shouldBe null
                val offline = DeletingPhone(Server(), backgroundScope, online = false)
                offline.delete(RecentSignIn.Google) shouldBe nothingWritten(DeleteAccountResult.NeedsConnection)
                offline.steps shouldBe emptyList()
                val signedOut = DeletingPhone(Server().apply { authUser = false }, backgroundScope)
                signedOut.delete(PASSWORD) shouldBe nothingWritten(Failed)
                signedOut.steps shouldBe emptyList()
                val wrong = DeletingPhone(Server(), backgroundScope)
                wrong.passwords.reauthenticateAnswer = PasswordAnswer.Refused
                wrong.delete(PASSWORD) shouldBe nothingWritten(DeleteAccountResult.WrongPassword)
                wrong.steps shouldBe listOf("reauthenticate")
                val coded = DeletingPhone(Server(), backgroundScope)
                coded.passwords.reauthenticateAnswer = PasswordAnswer.SecondFactorRequired
                coded.delete(PASSWORD) shouldBe nothingWritten(DeleteAccountResult.SecondFactorNeeded)
                coded.steps shouldBe listOf("reauthenticate")
                val closed = DeletingPhone(Server(), backgroundScope)
                closed.google.answer = GoogleIdToken.Cancelled
                closed.delete(RecentSignIn.Google) shouldBe nothingWritten(DeleteAccountResult.Cancelled)
                closed.steps shouldBe listOf("idToken")
                listOf(offline, signedOut, wrong, coded, closed).forEach { it.marker.saved shouldBe null }
            }
        }

        // trace: M3-13.3
        test("the ends of the own lists go from best to worst, so the worst of several is their maximum") {
            listOf(OwnLists.Gone, OwnLists.Waiting).max() shouldBe OwnLists.Waiting
            listOf(OwnLists.Left, OwnLists.Waiting, OwnLists.Gone).max() shouldBe OwnLists.Left
        }

        // trace: M3-13.3 AUTH-04.5
        test("a history too long for one day keeps the account and the marker, and each later start goes on") {
            runTest {
                scenarios.forEach { (name, start) ->
                    val server = start.first().apply { historyDays = 2 }
                    val phone = DeletingPhone(server, backgroundScope)
                    val waits = DeleteAccountRun(DeleteAccountResult.NextDay, wrote = true, resumes = true)
                    withClue(name) {
                        phone.delete(PASSWORD) shouldBe waits
                        phone.steps shouldBe SIGNED_IN + start.second + "deleteHistory"
                        val nextStart = DeletingPhone(server, backgroundScope, marker = phone.marker)
                        nextStart.delete.resume() shouldBe waits
                        server.authUser shouldBe true
                        server.authAnswer = DeletionAnswer.RecentSignInRequired // the sign-in is a day old
                        nextStart.delete.resume()?.result shouldBe DeleteAccountResult.SignInAgain
                        server.authAnswer = DeletionAnswer.Done
                        nextStart.delete(PASSWORD) shouldBe DELETED
                        server.steps.count { it == "deleteHistory" } shouldBe 2
                        server.accountGone()
                    }
                }
            }
        }

        // trace: M2-316 AUTH-04.4
        test("the caller is told that the deletion starts only once the sign-in has passed") {
            runTest {
                val phone = DeletingPhone(Server(), backgroundScope)
                phone.delete(PASSWORD) { phone.steps += "deleting" }
                phone.steps.take(3) shouldBe listOf("reauthenticate", "deleting", "saveMarker")
                val wrong = DeletingPhone(Server(), backgroundScope)
                wrong.passwords.reauthenticateAnswer = PasswordAnswer.Refused
                wrong.delete(PASSWORD) { wrong.steps += "deleting" }
                wrong.steps shouldBe listOf("reauthenticate")
                val closed = DeletingPhone(Server(), backgroundScope)
                closed.google.answer = GoogleIdToken.Cancelled
                closed.delete(RecentSignIn.Google) { closed.steps += "deleting" }
                closed.steps shouldBe listOf("idToken")
            }
        }

        test("AUTH-04.4, AUTH-09.3: after the code the deletion runs from the marker on, with no sign-in again") {
            runTest {
                scenarios.forEach { (name, start) ->
                    val phone = DeletingPhone(start.first(), backgroundScope)
                    withClue(name) {
                        phone.delete.afterCode() shouldBe DELETED
                        phone.steps shouldBe listOf("saveMarker") + start.second + GONE + SIGNED_OUT
                    }
                }
            }
        }

        test("AUTH-04.4: after the code, offline, signed out or transfer first writes nothing and keeps no marker") {
            runTest {
                val offline = DeletingPhone(Server(), backgroundScope, online = false)
                offline.delete.afterCode() shouldBe nothingWritten(DeleteAccountResult.NeedsConnection)
                val signedOut = DeletingPhone(Server().apply { authUser = false }, backgroundScope)
                signedOut.delete.afterCode() shouldBe nothingWritten(Failed)
                val owner = DeletingPhone(Server(owner = ME), backgroundScope)
                owner.delete.afterCode() shouldBe nothingWritten(DeleteAccountResult.TransferFirst)
                owner.steps shouldBe listOf("saveMarker", "deleteMarker")
                listOf(offline, signedOut, owner).forEach { it.marker.saved shouldBe null }
                offline.steps shouldBe emptyList()
                signedOut.steps shouldBe emptyList()
            }
        }

        test(
            "P7, from every start: a crash after any write, then the next start finishes the deletion, with no sign-in",
        ) {
            checkAll(Exhaustive.collection(scenarios.keys)) { name ->
                runTest {
                    val writes = scenarios.getValue(name).second + GONE
                    writes.forEach {
                        val server = scenarios.getValue(name).first().apply { crashAfter = it }
                        val authGone = it == "deleteAuthUser" // nobody signed in: SignedOutCleanup's clear deletes it
                        withClue("$name, crash after $it") {
                            val crashed = DeletingPhone(server, backgroundScope)
                            shouldThrow<Crash> { crashed.delete(RecentSignIn.Google) }
                            crashed.marker.saved shouldBe ME
                            server.crashAfter = null
                            val crashedAt = server.steps.size
                            val restarted = DeletingPhone(server, backgroundScope, marker = crashed.marker)
                            restarted.delete.resume() shouldBe DELETED.takeUnless { authGone }
                            server.accountGone()
                            restarted.marker.saved shouldBe ME.takeIf { authGone }
                            val signIn = listOf("reauthenticate", "idToken")
                            server.steps.drop(crashedAt).filter { s -> s in signIn } shouldBe emptyList()
                            // M2-24: a list step the crashed run finished writes nothing again; the ones after it do.
                            server.steps.drop(crashedAt).filter { s -> s in LIST_STEPS } shouldBe
                                writes.drop(writes.indexOf(it) + 1).filter { s -> s in LIST_STEPS }
                        }
                    }
                }
            }
        }

        test("from every start, a refused write fails after writing, with the Auth user kept; a run again finishes") {
            checkAll(Exhaustive.collection(scenarios.keys)) { name ->
                runTest {
                    val writes = scenarios.getValue(name).second + GONE
                    writes.forEach {
                        val server = scenarios.getValue(name).first().apply { refused = setOf(it) }
                        withClue("$name, $it refused") {
                            val failed = DeletingPhone(server, backgroundScope)
                            failed.delete(PASSWORD) shouldBe DeleteAccountRun(Failed, wrote = true, resumes = true)
                            server.authUser shouldBe true
                            // Nothing after the refused write: no leave after a failed anonymise (M2-24).
                            server.steps.filter { s -> s in writes }.distinct() shouldBe
                                writes.takeWhile { w -> w != it }
                            failed.marker.saved shouldBe ME
                            server.refused = emptySet()
                            DeletingPhone(server, backgroundScope, marker = failed.marker).delete.resume() shouldBe
                                DELETED
                        }
                    }
                }
            }
        }

        test("the Auth user's delete: a stale sign-in asks to sign in again, offline needs a connection") {
            val expected =
                mapOf(
                    DeletionAnswer.RecentSignInRequired to DeleteAccountResult.SignInAgain,
                    DeletionAnswer.NoConnection to DeleteAccountResult.NeedsConnection,
                    DeletionAnswer.Failed to Failed,
                )
            runTest {
                expected.forEach { (answer, result) ->
                    val server = Server().apply { authAnswer = answer }
                    val phone = DeletingPhone(server, backgroundScope)
                    withClue(answer) {
                        phone.delete(PASSWORD) shouldBe DeleteAccountRun(result, wrote = true, resumes = true)
                        server.authUser shouldBe true
                        phone.marker.saved shouldBe ME
                        // At the next start, the same answer; for a stale sign-in, the user is asked to sign in again.
                        val restarted = DeletingPhone(server, backgroundScope, marker = phone.marker)
                        restarted.delete.resume() shouldBe DeleteAccountRun(result, wrote = true, resumes = true)
                        restarted.marker.saved shouldBe ME
                    }
                    server.authAnswer = DeletionAnswer.Done
                    DeletingPhone(server, backgroundScope, marker = phone.marker).delete(PASSWORD) shouldBe DELETED
                    phone.marker.saved shouldBe null
                }
            }
        }

        test("failed reads, a household that never settles, disagreeing reads, a transfer to the caller in the leave") {
            runTest {
                val unread = DeletingPhone(Server().apply { reads = false }, backgroundScope)
                unread.delete(PASSWORD) shouldBe nothingWritten(Failed)
                unread.steps shouldBe SIGNED_IN + "deleteMarker"
                unread.marker.saved shouldBe null
                val unlisted = DeletingPhone(Server(owner = ME).apply { membersRead = false }, backgroundScope)
                unlisted.delete(PASSWORD) shouldBe nothingWritten(Failed)
                unlisted.marker.saved shouldBe null
                val stuck = DeletingPhone(Server().apply { this.stuck = true }, backgroundScope)
                stuck.delete(PASSWORD) shouldBe DeleteAccountRun(Failed, wrote = true, resumes = true)
                stuck.server.readCount shouldBe WRITE_ATTEMPTS
                stuck.marker.saved shouldBe ME
                DeletingPhone(Server().apply { disagree = 1 }, backgroundScope).delete(PASSWORD) shouldBe DELETED
                val transferred = DeletingPhone(Server().apply { transferOnLeave = true }, backgroundScope)
                transferred.delete(PASSWORD) shouldBe
                    DeleteAccountRun(DeleteAccountResult.TransferFirst, wrote = true, resumes = false)
                transferred.marker.saved shouldBe null
                val elsewhere = DeletingPhone(Server(owner = ME, members = mutableSetOf(ME)), backgroundScope)
                elsewhere.server.deletedElsewhere = true
                elsewhere.delete(PASSWORD) shouldBe DELETED
                elsewhere.steps shouldBe
                    SIGNED_IN + listOf("anonymise", "cleanUp", "unshare", "clearHouseholdId") + GONE + SIGNED_OUT
            }
        }

        test("the check confirms for everyone else; offline it needs a connection; a failed read fails") {
            runTest {
                scenarios.forEach { (name, start) ->
                    val phone = DeletingPhone(start.first(), backgroundScope)
                    withClue(name) {
                        phone.delete.check() shouldBe DeleteAccountCheck.Confirm
                        phone.steps shouldBe emptyList()
                    }
                }
                val offline = DeletingPhone(Server(owner = ME), backgroundScope, online = false)
                offline.delete.check() shouldBe DeleteAccountCheck.NeedsConnection
                offline.server.readCount shouldBe 0
                offline.steps shouldBe emptyList()
                DeletingPhone(Server().apply { reads = false }, backgroundScope).delete.check() shouldBe
                    DeleteAccountCheck.Failed
                val unlisted = Server(owner = ME).apply { membersRead = false }
                DeletingPhone(unlisted, backgroundScope).delete.check() shouldBe DeleteAccountCheck.Failed
                DeletingPhone(Server().apply { authUser = false }, backgroundScope).delete.check() shouldBe
                    DeleteAccountCheck.Failed
            }
        }

        test("a copy that cannot be cleared: the account and the credential state are gone; SignedOutCleanup clears") {
            runTest {
                val phone = DeletingPhone(Server(), backgroundScope)
                phone.userData.clearFails = true
                phone.delete(PASSWORD) shouldBe DELETED
                phone.steps.takeLast(4) shouldBe SIGNED_OUT - "deleteMarker"
                phone.marker.saved shouldBe ME // signed out: resume() ignores it; SignedOutCleanup clears
                phone.server.accountGone()
            }
        }

        test("M1-32.4: the marker is saved after the sign-in, before the first write; a failed save writes nothing") {
            runTest {
                val phone = DeletingPhone(Server(), backgroundScope)
                phone.marker.saveFails = true
                phone.delete(PASSWORD) shouldBe nothingWritten(Failed)
                phone.steps shouldBe SIGNED_IN
                phone.server.members shouldBe setOf(ME, OTHER)
            }
        }

        // trace: M2-372.1.2
        // trace: M2-372.1.2.1
        for (who in listOf("the last member", "a plain member")) {
            test("on a full phone the deletion of $who fails at once with the account kept; with room it finishes") {
                runTest {
                    val server = scenarios.getValue(who).first().apply { fullPhone = true }
                    val full = DeletingPhone(server, backgroundScope)
                    full.delete(PASSWORD) shouldBe DeleteAccountRun(Failed, wrote = true, resumes = true)
                    server.readCount shouldBe 1 // no further try
                    server.steps.filter { it in GONE } shouldBe emptyList()
                    server.fullPhone = false
                    DeletingPhone(server, backgroundScope, marker = full.marker).delete.resume() shouldBe DELETED
                }
            }
        }

        test(
            "M1-32.4: after a run that wrote, a run again keeps the marker when it writes nothing, but transfer first",
        ) {
            runTest {
                val first = DeletingPhone(Server().apply { refused = setOf("leave") }, backgroundScope)
                first.delete(PASSWORD) shouldBe DeleteAccountRun(Failed, wrote = true, resumes = true)
                first.server.reads = false
                val again = DeletingPhone(first.server, backgroundScope, marker = first.marker)
                again.delete(PASSWORD) shouldBe nothingWritten(Failed, resumes = true)
                again.marker.saved shouldBe ME
                again.delete.resume() shouldBe nothingWritten(Failed, resumes = true)
                again.marker.saved shouldBe ME
                DeletingPhone(first.server, backgroundScope, online = false, marker = first.marker).run {
                    delete.resume() shouldBe nothingWritten(DeleteAccountResult.NeedsConnection, resumes = true)
                    delete(PASSWORD) shouldBe nothingWritten(DeleteAccountResult.NeedsConnection, resumes = true)
                    marker.saved shouldBe ME
                }
                val refused = DeletingPhone(first.server, backgroundScope, marker = first.marker)
                refused.passwords.reauthenticateAnswer = PasswordAnswer.Refused
                refused.delete(PASSWORD) shouldBe nothingWritten(DeleteAccountResult.WrongPassword, resumes = true)
                refused.marker.saved shouldBe ME
                // Transfer first deletes it all the same: the user transfers first.
                first.server.reads = true
                first.server.owner = ME
                again.delete.resume() shouldBe nothingWritten(DeleteAccountResult.TransferFirst)
                again.marker.saved shouldBe null
            }
        }

        test("M1-32.4: no marker, a marker of another uid, or nobody signed in: the start resumes nothing") {
            runTest {
                listOf(null to true, OTHER to true, ME to false).forEach { (marked, signedIn) ->
                    val server = Server().apply { authUser = signedIn }
                    val phone = DeletingPhone(server, backgroundScope, marker = FakeDeletionMarker(marked))
                    withClue("marker $marked, signed in $signedIn") {
                        phone.delete.resume() shouldBe null
                        phone.steps shouldBe emptyList()
                        phone.marker.saved shouldBe marked
                    }
                }
            }
        }

        // trace: M3-13.3.1.1 AUTH-04.5
        test("the start hears that the deletion goes on, once and before its first read, and only when it does") {
            runTest {
                val goesOn = Triple(ME, true, true)
                val none = listOf(Triple(null, true, true), Triple(OTHER, true, true), Triple(ME, false, true))
                (none + Triple(ME, true, false) + goesOn).forEach { case ->
                    val (marked, signedIn, online) = case
                    val server = Server().apply { authUser = signedIn }
                    val phone = DeletingPhone(server, backgroundScope, online, marker = FakeDeletionMarker(marked))
                    val readsBefore = mutableListOf<Int>()
                    withClue("marker $marked, signed in $signedIn, online $online") {
                        phone.delete.resume { readsBefore += server.readCount }
                        readsBefore shouldBe if (case == goesOn) listOf(0) else emptyList()
                    }
                }
            }
        }

        test("M2-133: a deletion is unfinished only while the marker is the signed-in user's") {
            runTest {
                listOf(
                    Triple(ME, true, true),
                    Triple(null, true, false),
                    Triple(OTHER, true, false),
                    Triple(ME, false, false),
                    Triple(null, false, false),
                ).forEach { (marked, signedIn, unfinished) ->
                    val server = Server().apply { authUser = signedIn }
                    val phone = DeletingPhone(server, backgroundScope, marker = FakeDeletionMarker(marked))
                    withClue("marker $marked, signed in $signedIn") {
                        phone.delete.isUnfinished() shouldBe unfinished
                        phone.steps shouldBe emptyList()
                        phone.marker.saved shouldBe marked
                    }
                }
            }
        }

        test("M1-32.4: a run writing nothing replaces another uid's marker, then deletes it; a failed delete keeps") {
            runTest {
                listOf(false, true).forEach { deleteFails ->
                    val server = Server().apply { reads = false }
                    val marker = FakeDeletionMarker(OTHER, deleteFails = deleteFails, steps = server.steps)
                    val phone = DeletingPhone(server, backgroundScope, marker = marker)
                    phone.delete(PASSWORD) shouldBe nothingWritten(Failed, resumes = deleteFails)
                    phone.steps shouldBe SIGNED_IN + "deleteMarker"
                    marker.saved shouldBe ME.takeIf { deleteFails } // the next start resumes the deletion asked for
                }
            }
        }
    })
