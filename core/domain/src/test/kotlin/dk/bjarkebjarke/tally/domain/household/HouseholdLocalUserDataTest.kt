package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholdNameStore
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.checkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val ME = "me"
private val HOME = HouseholdNameCopy("home", "Home")

/** One user removed from "home"; the self-heal reads [facts] and every clear succeeds. */
private class RemovedStart : HouseholdStart {
    var facts: HouseholdFacts = HouseholdFacts.InHousehold(HOME.householdId, false, HouseholdDoc.Refused)
    var reads = 0

    override fun signedInUid() = ME

    override suspend fun read(uid: String): HouseholdFacts {
        reads++
        return facts
    }

    override suspend fun clear(uid: String) = true
}

/** One phone: Firestore's copy, the household-name copy and the self-heal, cleared as one [userData]. */
private class Phone(
    clearFails: Boolean = false,
    deleteFails: Boolean = false,
) {
    val steps = mutableListOf<String>()
    val firestore = FakeLocalUserData(clearFails = clearFails, steps = steps)
    val names = FakeHouseholdNameStore(HOME, deleteFails = deleteFails, steps = steps)
    val start = RemovedStart()
    val notices = SelfHealNotices(start, names)
    val userData = HouseholdLocalUserData(firestore, names, notices)
}

/** M1-186: step 3 of the M1-14 sign-out deletes the household-name copy next to clearPersistence (HH-06 name). */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdLocalUserDataTest :
    FunSpec({
        test("a clear deletes Firestore's copy, then the name copy, and forgets the notice; false if either failed") {
            checkAll(Arb.boolean(), Arb.boolean()) { clearFails, deleteFails ->
                val phone = Phone(clearFails, deleteFails)
                phone.notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                phone.start.facts = HouseholdFacts.NoHousehold

                phone.userData.clear() shouldBe (!clearFails && !deleteFails)

                phone.steps shouldBe listOf("clear", "cleared", "deleteName")
                phone.names.saved shouldBe if (deleteFails) HOME else null
                phone.notices.pending().first() shouldBe null // forgotten: read again, with nothing to heal
                phone.start.reads shouldBe 2
            }
        }

        test("the pending-writes wait and the unsent-changes answer are Firestore's") {
            val phone = Phone()
            phone.firestore.waitFails = true
            phone.firestore.unsentChangesSeen = true
            phone.userData.awaitPendingWrites() shouldBe false
            phone.userData.unsentChangesSeen() shouldBe true
            phone.names.saved shouldBe HOME
        }

        test("signing out deletes the name copy; a failed delete fails the sign-out as a failed clear does") {
            runTest {
                checkAll(Arb.boolean()) { deleteFails ->
                    val phone = Phone(deleteFails = deleteFails)
                    val signOut =
                        SignOut(
                            FakeConnectivity(),
                            phone.userData,
                            FakeAuthentication(steps = phone.steps),
                            FakeGoogleCredentials(steps = phone.steps),
                            backgroundScope,
                        )

                    val result = signOut()

                    if (deleteFails) {
                        result shouldBe SignOutResult.Failed
                        phone.steps shouldBe listOf("awaitPendingWrites", "clear", "cleared", "deleteName")
                    } else {
                        result shouldBe SignOutResult.SignedOut
                        phone.steps shouldBe
                            listOf(
                                "awaitPendingWrites",
                                "clear",
                                "cleared",
                                "deleteName",
                                "signOut",
                                "clearCredentialState",
                            )
                        phone.names.saved shouldBe null
                    }
                }
            }
        }

        test("a sign-out Firebase made by itself deletes the name copy and the notice too (SignedOutCleanup)") {
            runTest {
                val phone = Phone()
                phone.notices.pending().first() shouldBe HouseholdNotice.Removed("Home")
                val session = FakeSessionState(signedIn = true)
                SignedOutCleanup(session, phone.userData, backgroundScope).start()
                runCurrent()
                phone.names.saved shouldBe HOME

                phone.start.facts = HouseholdFacts.NoHousehold
                session.signedIn = false
                runCurrent()

                phone.names.saved shouldBe null
                phone.notices.pending().first() shouldBe null
            }
        }

        test("a cancelled caller still deletes the name copy once Firestore's clear has started") {
            runTest {
                val phone = Phone()
                val clearing = CompletableDeferred<Unit>()
                phone.firestore.clearGate = clearing
                val caller = launch { phone.userData.clear() }
                runCurrent()
                caller.cancel()
                clearing.complete(Unit)
                runCurrent()
                phone.names.saved shouldBe null
            }
        }
    })
