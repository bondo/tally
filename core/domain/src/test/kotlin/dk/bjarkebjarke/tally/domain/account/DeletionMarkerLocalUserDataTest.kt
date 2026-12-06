package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.checkAll

private const val ME = "me"

/** M1-32.4: the sign-out steps delete the deletion marker with the phone's data (the order: DeleteAccountTest). */
class DeletionMarkerLocalUserDataTest :
    FunSpec({
        test("clear: the phone's data, then the marker only after a clear that worked; false if either failed") {
            checkAll(Arb.boolean(), Arb.boolean()) { clearFails, deleteFails ->
                val steps = mutableListOf<String>()
                val marker = FakeDeletionMarker(ME, deleteFails = deleteFails, steps = steps)
                val userData =
                    DeletionMarkerLocalUserData(FakeLocalUserData(clearFails = clearFails, steps = steps), marker)

                userData.clear() shouldBe (!clearFails && !deleteFails)

                steps shouldBe listOf("clear", "cleared") + listOfNotNull("deleteMarker".takeUnless { clearFails })
                marker.saved shouldBe if (clearFails || deleteFails) ME else null
            }
        }
    })
