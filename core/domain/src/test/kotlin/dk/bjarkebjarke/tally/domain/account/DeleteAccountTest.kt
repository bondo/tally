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
private val SIGNED_OUT = listOf("clear", "cleared", "signOut", "clearCredentialState")
private val GONE = listOf("deleteUserDoc", "deleteAuthUser")
private val DELETED = DeleteAccountRun(Deleted, wrote = true)

private fun nothingWritten(result: DeleteAccountResult) = DeleteAccountRun(result, wrote = false)

/** The process ends right after a write; thrown as the only exception the interfaces let through. */
private class Crash : CancellationException("crash")

/**
 * The server of PLAN 3.1 for [ME]: `users/{uid}.householdId`, the household [HOME] with its [owner], [members] and
 * tombstone flag, and the Auth user. A write the rules deny, or one in [refused], is refused; [crashAfter] ends the
 * process right after that write. Every write is appended to [steps] once it is done.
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
    var refused = emptySet<String>()
    var readCount = 0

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

    override suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ) = false

    override suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ) = write("cleanUp", deleted && owner == uid) { members.clear() }

    override suspend fun leave(householdId: String): Leaving =
        when {
            transferOnLeave -> Leaving.Owner.also { owner = ME }
            householdId != HOME || stuck || deleted || ME !in members -> Leaving.NotMember
            owner == ME -> Leaving.Owner
            write("leave") { leaveHome() } -> Leaving.Left
            else -> Leaving.Failed
        }

    /** As the real one: the soft delete, then the cleanup, then the clear; a failed cleanup or clear still Deleted. */
    override suspend fun deleteHousehold(householdId: String): Deletion {
        if (deletedElsewhere) deleted = true
        val softDeleted = householdId == HOME && !deleted && owner == ME && write("softDelete") { deleted = true }
        if (softDeleted && write("cleanUp") { members.clear() }) write("clearHouseholdId") { this.householdId = null }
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
    }
}

/** Where [ME] starts, by name, each with a users doc and an Auth user, and the household writes it takes in order. */
private val scenarios: Map<String, Pair<() -> Server, List<String>>> =
    mapOf(
        "a plain member" to ({ Server() } to listOf("leave")),
        "the last member" to
            ({ Server(owner = ME, members = mutableSetOf(ME)) } to listOf("softDelete", "cleanUp", "clearHouseholdId")),
        "no household" to ({ Server(householdId = null, members = mutableSetOf(OTHER)) } to emptyList()),
        "removed" to ({ Server(members = mutableSetOf(OTHER)) } to listOf("clearHouseholdId")),
        "the own tombstone" to ({ Server(owner = ME, deleted = true) } to listOf("cleanUp", "clearHouseholdId")),
        "another's tombstone" to ({ Server(deleted = true) } to listOf("deleteOwnMember", "clearHouseholdId")),
    )

/** One phone over [server]; its fakes and the server share the server's steps. */
private class DeletingPhone(
    val server: Server,
    scope: CoroutineScope,
    online: Boolean = true,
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
            SignOut(connectivity, userData, FakeAuthentication(steps = steps), google, scope),
        )
}

/** AUTH-04, M1-32.2: the order of PLAN 3.1 Account deletion over a model of the server, with fakes for the rest. */
class DeleteAccountTest :
    FunSpec({
        test("from every start: the recent sign-in, the household's writes, users/{uid}, the Auth user, the sign-out") {
            runTest {
                scenarios.forEach { (name, start) ->
                    val phone = DeletingPhone(start.first(), backgroundScope)
                    withClue(name) {
                        phone.delete(PASSWORD) shouldBe DELETED
                        phone.steps shouldBe listOf("reauthenticate") + start.second + GONE + SIGNED_OUT
                        phone.server.accountGone()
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
                owner.steps shouldBe listOf("reauthenticate")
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
                val closed = DeletingPhone(Server(), backgroundScope)
                closed.google.answer = GoogleIdToken.Cancelled
                closed.delete(RecentSignIn.Google) shouldBe nothingWritten(DeleteAccountResult.Cancelled)
                closed.steps shouldBe listOf("idToken")
            }
        }

        test(
            "P7, from every start: a crash after any write but the Auth user's, then a run again, deletes the account",
        ) {
            checkAll(Exhaustive.collection(scenarios.keys)) { name ->
                runTest {
                    (scenarios.getValue(name).second + "deleteUserDoc").forEach {
                        val server = scenarios.getValue(name).first().apply { crashAfter = it }
                        withClue("$name, crash after $it") {
                            shouldThrow<Crash> { DeletingPhone(server, backgroundScope).delete(RecentSignIn.Google) }
                            server.crashAfter = null
                            DeletingPhone(server, backgroundScope).delete(RecentSignIn.Google) shouldBe DELETED
                            server.accountGone()
                        }
                    }
                }
            }
        }

        test("from every start, a refused write fails after writing, with the Auth user kept; a run again finishes") {
            checkAll(Exhaustive.collection(scenarios.keys)) { name ->
                runTest {
                    (scenarios.getValue(name).second + GONE).forEach {
                        val server = scenarios.getValue(name).first().apply { refused = setOf(it) }
                        withClue("$name, $it refused") {
                            DeletingPhone(server, backgroundScope).delete(PASSWORD) shouldBe
                                DeleteAccountRun(Failed, wrote = true)
                            server.authUser shouldBe true
                            server.refused = emptySet()
                            DeletingPhone(server, backgroundScope).delete(PASSWORD) shouldBe DELETED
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
                    withClue(answer) {
                        DeletingPhone(server, backgroundScope).delete(PASSWORD) shouldBe DeleteAccountRun(result, true)
                        server.authUser shouldBe true
                    }
                    server.authAnswer = DeletionAnswer.Done
                    DeletingPhone(server, backgroundScope).delete(PASSWORD) shouldBe DELETED
                }
            }
        }

        test("failed reads, a household that never settles, disagreeing reads, a transfer to the caller in the leave") {
            runTest {
                val unread = DeletingPhone(Server().apply { reads = false }, backgroundScope)
                unread.delete(PASSWORD) shouldBe nothingWritten(Failed)
                unread.steps shouldBe listOf("reauthenticate")
                val unlisted = Server(owner = ME).apply { membersRead = false }
                DeletingPhone(unlisted, backgroundScope).delete(PASSWORD) shouldBe nothingWritten(Failed)
                val stuck = Server().apply { this.stuck = true }
                DeletingPhone(stuck, backgroundScope).delete(PASSWORD) shouldBe DeleteAccountRun(Failed, wrote = true)
                stuck.readCount shouldBe WRITE_ATTEMPTS
                DeletingPhone(Server().apply { disagree = 1 }, backgroundScope).delete(PASSWORD) shouldBe DELETED
                val transferred = Server().apply { transferOnLeave = true }
                DeletingPhone(transferred, backgroundScope).delete(PASSWORD) shouldBe
                    DeleteAccountRun(DeleteAccountResult.TransferFirst, wrote = true)
                val elsewhere = DeletingPhone(Server(owner = ME, members = mutableSetOf(ME)), backgroundScope)
                elsewhere.server.deletedElsewhere = true
                elsewhere.delete(PASSWORD) shouldBe DELETED
                elsewhere.steps shouldBe listOf("reauthenticate", "cleanUp", "clearHouseholdId") + GONE + SIGNED_OUT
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
                phone.steps.takeLast(4) shouldBe SIGNED_OUT
                phone.server.accountGone()
            }
        }
    })
