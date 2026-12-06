package dk.bjarkebjarke.tally.domain.account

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
private const val PASSWORD = "correct horse battery"
private val SIGNED_OUT = listOf("clear", "cleared", "signOut", "clearCredentialState")
private val GONE = listOf("deleteUserDoc", "deleteAuthUser")

/** The process ends right after a write; thrown as the only exception the interfaces let through. */
private class Crash : CancellationException("crash")

/**
 * The server of PLAN 3.1 for [ME]: `users/{uid}.householdId`, the household [HOME] with its [owner], [members] and
 * tombstone flag, and the Auth user. A write the rules deny, or one in [refused], is refused; [crashAfter] ends the
 * process right after that write. Every write is appended to [steps] once it is done.
 */
private class Server(
    val steps: MutableList<String>,
    var householdId: String? = HOME,
    var owner: String = OTHER,
    val members: MutableSet<String> = mutableSetOf(ME, OTHER),
    var deleted: Boolean = false,
) : HouseholdStart,
    Households by FakeHouseholds(),
    AccountDeletion {
    var authUser = true
    var authAnswer = DeletionAnswer.Done
    var googleAnswer = DeletionAnswer.Done
    var reads = true
    var membersRead = true
    var stuck = false
    var crashAfter: String? = null
    var refused = emptySet<String>()
    var readCount = 0
    val googleTokens = mutableListOf<String>()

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
                uid in members -> HouseholdDoc.Live(owner)
                else -> HouseholdDoc.Refused
            }
        val id = householdId ?: return HouseholdFacts.NoHousehold.takeIf { reads }
        return HouseholdFacts.InHousehold(id, uid in members, doc).takeIf { reads }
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
            stuck || deleted || ME !in members -> Leaving.NotMember
            owner == ME -> Leaving.Owner
            write("leave") { leaveHome() } -> Leaving.Left
            else -> Leaving.Failed
        }

    /** As the real one: the soft delete, then the cleanup, then the clear; a failed cleanup or clear still Deleted. */
    override suspend fun deleteHousehold(householdId: String): Deletion {
        val softDeleted = !deleted && owner == ME && write("softDelete") { deleted = true }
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
        googleTokens += idToken
        return googleAnswer
    }

    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ) = (members - uid).isNotEmpty().takeIf { membersRead }

    override suspend fun deleteUserDoc(uid: String) = write("deleteUserDoc", this.householdId == null)

    override suspend fun deleteAuthUser(): DeletionAnswer {
        if (authAnswer != DeletionAnswer.Done) return authAnswer
        return if (write("deleteAuthUser") { authUser = false }) DeletionAnswer.Done else DeletionAnswer.Failed
    }
}

/** Where [ME] starts, by name; each holds a users doc and an Auth user. */
private val scenarios: Map<String, (MutableList<String>) -> Server> =
    mapOf(
        "a plain member" to { Server(it) },
        "the last member" to { Server(it, owner = ME, members = mutableSetOf(ME)) },
        "no household" to { Server(it, householdId = null, members = mutableSetOf(OTHER)) },
        "removed" to { Server(it, members = mutableSetOf(OTHER)) },
        "the own tombstone" to { Server(it, owner = ME, members = mutableSetOf(ME, OTHER), deleted = true) },
        "another's tombstone" to { Server(it, deleted = true) },
    )

/** One phone over [server]; its fakes and the server share [steps]. */
private class Phone(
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

private fun Server.accountGone() {
    withClue("member doc") { (ME in members) shouldBe false }
    withClue("householdId") { householdId shouldBe null }
    withClue("Auth user") { authUser shouldBe false }
    withClue("users doc") { steps.contains("deleteUserDoc") shouldBe true }
}

/** AUTH-04, M1-32.1: the order of PLAN 3.1 Account deletion over a model of the server, with fakes for the rest. */
class DeleteAccountTest :
    FunSpec({
        test("a plain member leaves after the recent sign-in, then users/{uid}, the Auth user and the sign-out go") {
            runTest {
                val phone = Phone(Server(mutableListOf()), backgroundScope)
                phone.delete(RecentSignIn.Password(PASSWORD)) shouldBe DeleteAccountResult.Deleted
                phone.steps shouldBe listOf("reauthenticate", "leave") + GONE + SIGNED_OUT
                phone.passwords.passwords shouldBe listOf(PASSWORD)
                phone.server.accountGone()
            }
        }

        test("the last member deletes the household first: soft delete, cleanup, clear") {
            runTest {
                val phone = Phone(scenarios.getValue("the last member")(mutableListOf()), backgroundScope)
                phone.delete(RecentSignIn.Password(PASSWORD)) shouldBe DeleteAccountResult.Deleted
                phone.steps shouldBe
                    listOf("reauthenticate", "softDelete", "cleanUp", "clearHouseholdId") + GONE + SIGNED_OUT
                phone.server.deleted shouldBe true
                phone.server.accountGone()
            }
        }

        test("without a household only users/{uid} and the Auth user go") {
            runTest {
                val phone = Phone(scenarios.getValue("no household")(mutableListOf()), backgroundScope)
                phone.delete(RecentSignIn.Password(PASSWORD)) shouldBe DeleteAccountResult.Deleted
                phone.steps shouldBe listOf("reauthenticate") + GONE + SIGNED_OUT
            }
        }

        test("an owner with other members transfers first: at the check, and after the sign-in nothing is written") {
            runTest {
                val phone = Phone(Server(mutableListOf(), owner = ME), backgroundScope)
                phone.delete.check() shouldBe DeleteAccountCheck.TransferFirst
                phone.delete(RecentSignIn.Password(PASSWORD)) shouldBe DeleteAccountResult.TransferFirst
                phone.steps shouldBe listOf("reauthenticate")
                phone.server.members shouldBe setOf(ME, OTHER)
                phone.server.authUser shouldBe true
            }
        }

        test("the check confirms for everyone else; offline it needs a connection; a failed read fails") {
            runTest {
                scenarios.forEach { (name, server) ->
                    withClue(name) { Phone(server(mutableListOf()), backgroundScope).delete.check() } shouldBe
                        DeleteAccountCheck.Confirm
                }
                Phone(Server(mutableListOf(), owner = ME), backgroundScope, online = false).delete.check() shouldBe
                    DeleteAccountCheck.NeedsConnection
                Phone(Server(mutableListOf()).apply { reads = false }, backgroundScope).delete.check() shouldBe
                    DeleteAccountCheck.Failed
                val unlisted = Server(mutableListOf(), owner = ME).apply { membersRead = false }
                Phone(unlisted, backgroundScope).delete.check() shouldBe DeleteAccountCheck.Failed
                Phone(Server(mutableListOf()).apply { authUser = false }, backgroundScope).delete.check() shouldBe
                    DeleteAccountCheck.Failed
            }
        }

        test("a refused or failed password sign-in writes nothing; an empty password asks Firebase nothing") {
            val expected =
                mapOf(
                    PasswordAnswer.Refused to DeleteAccountResult.WrongPassword,
                    PasswordAnswer.TooManyAttempts to DeleteAccountResult.TooManyAttempts,
                    PasswordAnswer.NoConnection to DeleteAccountResult.NeedsConnection,
                )
            runTest {
                PasswordAnswer.entries.filter { it != PasswordAnswer.Done }.forEach { answer ->
                    val phone = Phone(Server(mutableListOf()), backgroundScope)
                    phone.passwords.reauthenticateAnswer = answer
                    withClue(answer) {
                        phone.delete(RecentSignIn.Password(PASSWORD)) shouldBe
                            (expected[answer] ?: DeleteAccountResult.Failed)
                        phone.steps shouldBe listOf("reauthenticate")
                    }
                }
                val phone = Phone(Server(mutableListOf()), backgroundScope)
                phone.delete(RecentSignIn.Password("")) shouldBe DeleteAccountResult.WrongPassword
                phone.steps shouldBe emptyList()
            }
        }

        test("Google: the picked account's token signs in again; a refused one, a closed picker write nothing") {
            val expected =
                mapOf(
                    DeletionAnswer.Done to DeleteAccountResult.Deleted,
                    DeletionAnswer.Refused to DeleteAccountResult.WrongAccount,
                    DeletionAnswer.TooManyAttempts to DeleteAccountResult.TooManyAttempts,
                    DeletionAnswer.NoConnection to DeleteAccountResult.NeedsConnection,
                    DeletionAnswer.RecentSignInRequired to DeleteAccountResult.Failed,
                    DeletionAnswer.Failed to DeleteAccountResult.Failed,
                )
            runTest {
                expected.forEach { (answer, result) ->
                    val phone = Phone(Server(mutableListOf()).apply { googleAnswer = answer }, backgroundScope)
                    withClue(answer) { phone.delete(RecentSignIn.Google) shouldBe result }
                    phone.server.googleTokens shouldBe listOf("fake-google-id-token")
                    if (answer !=
                        DeletionAnswer.Done
                    ) {
                        phone.steps shouldBe listOf("idToken", "reauthenticateWithGoogle")
                    }
                }
                val picker =
                    mapOf(
                        GoogleIdToken.Cancelled to DeleteAccountResult.Cancelled,
                        GoogleIdToken.NoAccount to DeleteAccountResult.Failed,
                        GoogleIdToken.Failed to DeleteAccountResult.Failed,
                    )
                picker.forEach { (token, result) ->
                    val phone = Phone(Server(mutableListOf()), backgroundScope)
                    phone.google.answer = token
                    withClue(token) { phone.delete(RecentSignIn.Google) shouldBe result }
                    phone.steps shouldBe listOf("idToken")
                }
            }
        }

        test("offline or signed out: nothing is asked and nothing written") {
            runTest {
                val offline = Phone(Server(mutableListOf()), backgroundScope, online = false)
                offline.delete(RecentSignIn.Password(PASSWORD)) shouldBe DeleteAccountResult.NeedsConnection
                offline.steps shouldBe emptyList()
                val signedOut = Phone(Server(mutableListOf()).apply { authUser = false }, backgroundScope)
                signedOut.delete(RecentSignIn.Google) shouldBe DeleteAccountResult.Failed
                signedOut.steps shouldBe emptyList()
            }
        }

        test("P7: a crash after the soft delete, then a run again: no member doc remains and the account is gone") {
            runTest {
                val server = scenarios.getValue("the last member")(mutableListOf()).apply { crashAfter = "softDelete" }
                shouldThrow<Crash> { Phone(server, backgroundScope).delete(RecentSignIn.Password(PASSWORD)) }
                server.members shouldBe setOf(ME)
                Phone(server, backgroundScope).delete(RecentSignIn.Password(PASSWORD)) shouldBe
                    DeleteAccountResult.Deleted
                server.members shouldBe emptySet()
                server.accountGone()
            }
        }

        test("from every start, a crash after any write before the Auth user's, then a run again, ends the same") {
            checkAll(Exhaustive.collection(scenarios.keys)) { name ->
                runTest {
                    val clean = scenarios.getValue(name)(mutableListOf())
                    Phone(clean, backgroundScope).delete(RecentSignIn.Password(PASSWORD)) shouldBe
                        DeleteAccountResult.Deleted
                    clean.accountGone()
                    val writes = clean.steps.filter { it !in SIGNED_OUT && it != "reauthenticate" }
                    writes.filter { it != "deleteAuthUser" }.forEach { write ->
                        val server = scenarios.getValue(name)(mutableListOf()).apply { crashAfter = write }
                        withClue("$name, crash after $write") {
                            shouldThrow<Crash> { Phone(server, backgroundScope).delete(RecentSignIn.Google) }
                            server.crashAfter = null
                            Phone(server, backgroundScope).delete(RecentSignIn.Google) shouldBe
                                DeleteAccountResult.Deleted
                            server.accountGone()
                        }
                    }
                }
            }
        }

        test("from every start, a refused write fails with the Auth user kept; a run again finishes") {
            checkAll(Exhaustive.collection(scenarios.keys)) { name ->
                runTest {
                    val clean = scenarios.getValue(name)(mutableListOf())
                    Phone(clean, backgroundScope).delete(RecentSignIn.Google)
                    clean.steps
                        .filter { it in setOf("leave", "softDelete", "cleanUp", "clearHouseholdId") + GONE }
                        .forEach { write ->
                            val server = scenarios.getValue(name)(mutableListOf()).apply { refused = setOf(write) }
                            withClue("$name, $write refused") {
                                Phone(server, backgroundScope).delete(RecentSignIn.Google) shouldBe
                                    DeleteAccountResult.Failed
                                server.authUser shouldBe true
                                server.refused = emptySet()
                                Phone(server, backgroundScope).delete(RecentSignIn.Google) shouldBe
                                    DeleteAccountResult.Deleted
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
                    DeletionAnswer.Refused to DeleteAccountResult.Failed,
                    DeletionAnswer.Failed to DeleteAccountResult.Failed,
                )
            runTest {
                expected.forEach { (answer, result) ->
                    val server = Server(mutableListOf()).apply { authAnswer = answer }
                    withClue(answer) { Phone(server, backgroundScope).delete(RecentSignIn.Google) shouldBe result }
                    server.authUser shouldBe true
                    server.authAnswer = DeletionAnswer.Done
                    Phone(server, backgroundScope).delete(RecentSignIn.Google) shouldBe DeleteAccountResult.Deleted
                    server.accountGone()
                }
            }
        }

        test("a failed read fails before any write; a household that never settles fails after the write tries") {
            runTest {
                val unread = Phone(Server(mutableListOf()).apply { reads = false }, backgroundScope)
                unread.delete(RecentSignIn.Google) shouldBe DeleteAccountResult.Failed
                unread.steps shouldBe listOf("idToken", "reauthenticateWithGoogle")
                val stuck = Server(mutableListOf()).apply { this.stuck = true }
                Phone(stuck, backgroundScope).delete(RecentSignIn.Google) shouldBe DeleteAccountResult.Failed
                stuck.readCount shouldBe WRITE_ATTEMPTS
                stuck.authUser shouldBe true
                val unlisted = Server(mutableListOf(), owner = ME).apply { membersRead = false }
                Phone(unlisted, backgroundScope).delete(RecentSignIn.Google) shouldBe DeleteAccountResult.Failed
                unlisted.members shouldBe setOf(ME, OTHER)
            }
        }

        test("the account is gone even when the phone's copy could not be cleared (the signed-out cleanup retries)") {
            runTest {
                val phone = Phone(Server(mutableListOf()), backgroundScope)
                phone.userData.clearFails = true
                phone.delete(RecentSignIn.Google) shouldBe DeleteAccountResult.Deleted
                phone.server.accountGone()
            }
        }

        test("the password never shows in a log") {
            RecentSignIn.Password(PASSWORD).toString().contains(PASSWORD) shouldBe false
        }
    })
