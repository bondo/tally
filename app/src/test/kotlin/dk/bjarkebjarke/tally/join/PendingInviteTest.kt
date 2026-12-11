package dk.bjarkebjarke.tally.join

import dk.bjarkebjarke.tally.domain.household.InviteLink
import io.kotest.matchers.shouldBe
import org.junit.Test

private const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"
private const val OTHER = "Aq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"

// trace: M1-20.1 HH-03.2

/** M1-20.1 (HH-03): the code of an opened link waits here through sign-in, verification and the name step. */
class PendingInviteTest {
    private val pending = PendingInvite()

    @Test
    fun startsEmptyAndKeepsTheCodeOfAnOpenedLinkUntilCleared() {
        pending.code.value shouldBe null
        pending.offer(InviteLink.of(CODE))
        pending.code.value shouldBe CODE
        pending.clear()
        pending.code.value shouldBe null
    }

    @Test
    fun aLinkThatNamesNoCodeChangesNothing() {
        pending.offer("https://evil.example/invite/$CODE")
        pending.offer(null)
        pending.code.value shouldBe null
        pending.offer(InviteLink.of(CODE))
        pending.offer("https://tally.bjarkebjarke.dk/invite/short")
        pending.code.value shouldBe CODE
    }

    @Test
    fun aNewerLinkReplacesTheOlderOne() {
        pending.offer(InviteLink.of(CODE))
        pending.offer(InviteLink.of(OTHER))
        pending.code.value shouldBe OTHER
    }

    @Test
    fun aRestoredLinkFillsAFreshHolderOnceAndNeverReplacesWhatThisProcessDid() {
        pending.restore(InviteLink.of(CODE))
        pending.code.value shouldBe CODE
        pending.clear()
        pending.restore(InviteLink.of(CODE)) // an older activity's bundle after the join cleared it (R3-01)
        pending.code.value shouldBe null
        val offered = PendingInvite().also { it.offer(InviteLink.of(OTHER)) }
        offered.restore(InviteLink.of(CODE))
        offered.code.value shouldBe OTHER
        PendingInvite().also { it.restore(null) }.code.value shouldBe null
    }
}
