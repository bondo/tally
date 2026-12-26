package dk.bjarkebjarke.tally.data.session

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// trace: M2-366 AUTH-06.7

/** M2-366: when the gate's token read asks for the user to be read again, so the phone remembers a verified email. */
class RememberVerifiedTest {
    @Test
    fun `a verified claim the phone does not remember reloads the user once`() {
        reloads(claim = true, lastRead = false) shouldBe 1
    }

    @Test
    fun `no reload when the phone remembers it or the token does not say verified`() {
        val rows = listOf(true to true, false to false, false to true, null to false, "true" to false)
        for ((claim, lastRead) in rows) {
            withClue("claim $claim, last read $lastRead") { reloads(claim, lastRead) shouldBe 0 }
        }
    }

    private fun reloads(
        claim: Any?,
        lastRead: Boolean,
    ): Int {
        var reloads = 0
        rememberVerified(claim, lastRead) { reloads++ }
        return reloads
    }
}
