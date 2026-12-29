package dk.bjarkebjarke.tally.data.session

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// trace: M2-400 AUTH-06.7

/** M2-400: what the gate still knows of a user's claim when a later token cannot be read. */
class ClaimedVerifiedTest {
    @Test
    fun `nothing holds before a token is read`() {
        ClaimedVerified().holds("a") shouldBe false
    }

    @Test
    fun `only the JSON boolean true holds`() {
        for ((claim, holds) in listOf(true to true, false to false, null to false, "true" to false)) {
            withClue("claim $claim") { after("a" to claim).holds("a") shouldBe holds }
        }
    }

    @Test
    fun `a later token that does not say verified takes it back`() {
        for (claim in listOf(false, null, "true")) {
            withClue("claim $claim") { after("a" to true, "a" to claim).holds("a") shouldBe false }
        }
    }

    @Test
    fun `it holds for that user alone`() {
        after("a" to true).holds("b") shouldBe false
        after("a" to true, "b" to false).holds("b") shouldBe false
        after("a" to true, "b" to true).holds("a") shouldBe false
    }

    private fun after(vararg reads: Pair<String, Any?>) =
        ClaimedVerified().also { claimed -> reads.forEach { (uid, claim) -> claimed.read(uid, claim) } }
}
