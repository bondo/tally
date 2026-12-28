package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.checkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

// trace: M2-132

/**
 * M2-132 (review P-02, owner decision 7929668571): each person agrees to crash reports for themselves, so the clear of
 * the session's data turns the choice off, at sign-out, account deletion and whenever nobody is signed in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CrashReportsLocalUserDataTest :
    FunSpec({
        fun TestScope.signOut(
            userData: LocalUserData,
            online: Boolean = true,
        ) = SignOut(
            FakeConnectivity(online = online),
            userData,
            FakeAuthentication(),
            FakeGoogleCredentials(),
            backgroundScope,
        )

        test("clear: off whether it was on or off, also when the rest of the clear fails; its answer is kept") {
            checkAll(Arb.boolean(), Arb.boolean()) { wasOn, clearFails ->
                val crashReports = FakeCrashReports(sending = wasOn)
                val userData = CrashReportsLocalUserData(FakeLocalUserData(clearFails = clearFails), crashReports)

                userData.clear() shouldBe !clearFails

                crashReports.isSending() shouldBe false
            }
        }

        test("a choice that could not be saved fails the clear, which still runs, and the next sign-in clears again") {
            runTest(UnconfinedTestDispatcher()) {
                val crashReports = FakeCrashReports(sending = true, saveFails = true)
                val inner = FakeLocalUserData()
                val userData = CrashReportsLocalUserData(inner, crashReports)
                val session = FakeSessionState(signedIn = false)
                val cleanup = SignedOutCleanup(session, userData, backgroundScope, sessionEnds())

                cleanup.start()

                inner.steps shouldBe listOf("clear", "cleared")
                cleanup.cleared() shouldBe false
                crashReports.saveFails = false
                cleanup.cleared() shouldBe true
                userData.clear() shouldBe true
            }
        }

        test("a clear cut off before it ends has turned the choice off already") {
            runTest {
                val crashReports = FakeCrashReports(sending = true)
                val inner = FakeLocalUserData().apply { clearGate = CompletableDeferred() }
                val userData = CrashReportsLocalUserData(inner, crashReports)

                val clear = launch(start = CoroutineStart.UNDISPATCHED) { userData.clear() }

                inner.steps shouldBe listOf("clear")
                crashReports.isSending() shouldBe false
                clear.cancel()
            }
        }

        test("waiting for pending writes and asking about unsent changes keep the choice") {
            val crashReports = FakeCrashReports(sending = true)
            val userData = CrashReportsLocalUserData(FakeLocalUserData(unsentChangesSeen = true), crashReports)

            userData.awaitPendingWrites() shouldBe true
            userData.unsentChangesSeen() shouldBe true

            crashReports.isSending() shouldBe true
        }

        test("a sign-out that only asks its question keeps the choice; sign out anyway turns it off") {
            runTest(UnconfinedTestDispatcher()) {
                val crashReports = FakeCrashReports(sending = true)
                val signOut = signOut(CrashReportsLocalUserData(FakeLocalUserData(), crashReports), online = false)

                signOut().shouldBeInstanceOf<SignOutResult.ConfirmUnsentChanges>()
                crashReports.isSending() shouldBe true

                signOut.discardingUnsentChanges() shouldBe SignOutResult.SignedOut
                crashReports.isSending() shouldBe false
            }
        }

        test("the sign-out that ends an account deletion turns it off") {
            runTest(UnconfinedTestDispatcher()) {
                val crashReports = FakeCrashReports(sending = true)
                val signOut = signOut(CrashReportsLocalUserData(FakeLocalUserData(), crashReports))

                signOut.discardingUnsentChanges(accountDeleted = true) shouldBe SignOutResult.SignedOut

                crashReports.isSending() shouldBe false
            }
        }

        test("a process that ended before its clear began: the next signed-out start clears") {
            runTest(UnconfinedTestDispatcher()) {
                val crashReports = FakeCrashReports(sending = true)
                val inner = FakeLocalUserData()
                val userData = CrashReportsLocalUserData(inner, crashReports)

                SignedOutCleanup(FakeSessionState(signedIn = false), userData, backgroundScope, sessionEnds()).start()

                inner.steps shouldBe listOf("clear", "cleared")
                crashReports.isSending() shouldBe false
            }
        }

        test("a clear cut off part way is finished by the next signed-out start, over the same stored choice") {
            runTest(UnconfinedTestDispatcher()) {
                val crashReports = FakeCrashReports(sending = true)
                val cutOff = FakeLocalUserData().apply { clearGate = CompletableDeferred() }
                val first = launch { CrashReportsLocalUserData(cutOff, crashReports).clear() }
                first.cancel()
                val inner = FakeLocalUserData()
                val userData = CrashReportsLocalUserData(inner, crashReports)

                SignedOutCleanup(FakeSessionState(signedIn = false), userData, backgroundScope, sessionEnds()).start()

                cutOff.steps shouldBe listOf("clear")
                inner.steps shouldBe listOf("clear", "cleared")
                crashReports.isSending() shouldBe false
            }
        }

        test("a signed-in start keeps the choice") {
            runTest(UnconfinedTestDispatcher()) {
                val crashReports = FakeCrashReports(sending = true)
                val userData = CrashReportsLocalUserData(FakeLocalUserData(), crashReports)

                SignedOutCleanup(FakeSessionState(signedIn = true), userData, backgroundScope, sessionEnds()).start()

                crashReports.isSending() shouldBe true
            }
        }
    })
