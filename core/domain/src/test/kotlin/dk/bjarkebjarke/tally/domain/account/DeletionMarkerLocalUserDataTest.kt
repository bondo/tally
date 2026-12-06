package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest

private const val ME = "me"

/** M1-32.4: the sign-out steps delete the deletion marker with the rest of the phone's data. */
class DeletionMarkerLocalUserDataTest :
    FunSpec({
        test(
            "a clear clears the phone's data, then deletes the marker, also when that failed; false if either failed",
        ) {
            checkAll(Arb.boolean(), Arb.boolean()) { clearFails, deleteFails ->
                val steps = mutableListOf<String>()
                val marker = FakeDeletionMarker(ME, deleteFails = deleteFails, steps = steps)
                val userData =
                    DeletionMarkerLocalUserData(FakeLocalUserData(clearFails = clearFails, steps = steps), marker)

                userData.clear() shouldBe (!clearFails && !deleteFails)

                steps shouldBe listOf("clear", "cleared", "deleteMarker")
                marker.saved shouldBe if (deleteFails) ME else null
            }
        }

        test("the pending-writes wait and the unsent-changes answer are the phone data's; the marker stays") {
            val marker = FakeDeletionMarker(ME)
            val userData =
                DeletionMarkerLocalUserData(FakeLocalUserData(waitFails = true, unsentChangesSeen = true), marker)
            userData.awaitPendingWrites() shouldBe false
            userData.unsentChangesSeen() shouldBe true
            marker.saved shouldBe ME
        }

        test("signing out deletes the marker; a failed delete fails the sign-out as a failed clear does") {
            runTest {
                checkAll(Arb.boolean()) { deleteFails ->
                    val steps = mutableListOf<String>()
                    val marker = FakeDeletionMarker(ME, deleteFails = deleteFails, steps = steps)
                    val signOut =
                        SignOut(
                            FakeConnectivity(),
                            DeletionMarkerLocalUserData(FakeLocalUserData(steps = steps), marker),
                            FakeAuthentication(steps = steps),
                            FakeGoogleCredentials(steps = steps),
                            backgroundScope,
                        )

                    val signedOut = listOf("awaitPendingWrites", "clear", "cleared", "deleteMarker")
                    if (deleteFails) {
                        signOut() shouldBe SignOutResult.Failed
                        steps shouldBe signedOut
                        marker.saved shouldBe ME
                    } else {
                        signOut() shouldBe SignOutResult.SignedOut
                        steps shouldBe signedOut + listOf("signOut", "clearCredentialState")
                        marker.saved shouldBe null
                    }
                }
            }
        }
    })
