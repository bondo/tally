package dk.bjarkebjarke.tally.data.session

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

// trace: M2-342 AUTH-02.1 AUTH-06.2 AUTH-06.6

/** M2-342: only the first token event may answer true before its token is read; the token's answer always follows. */
@OptIn(ExperimentalCoroutinesApi::class)
class GateAnswersTest {
    @Test
    fun `a start that may answer early does so without waiting for the token`() =
        runTest {
            answers(TokenRead(early = true) { awaitCancellation() }).first() shouldBe true
            currentTime shouldBe 0
        }

    @Test
    fun `the token's answer follows the early one and can take it back`() =
        runTest {
            answers(TokenRead(early = true) { false }).toList() shouldBe listOf(true, false)
            answers(TokenRead(early = true) { true }).toList() shouldBe listOf(true)
        }

    @Test
    fun `a start that may not answer early waits for the token`() =
        runTest {
            answers(TokenRead(early = false) { false }).toList() shouldBe listOf(false)
            answers(TokenRead(early = false) { true }).toList() shouldBe listOf(true)
        }

    /** A later event is no start: right after the email was verified the gate waits for the claim (M1-129). */
    @Test
    fun `a later event never answers early`() =
        runTest {
            val first = TokenRead(early = false) { false }
            val later = TokenRead(early = true) { false }

            answers(first, later).toList() shouldBe listOf(false)
        }

    private fun answers(vararg reads: TokenRead) =
        reads.iterator().let { next -> gateAnswers(List(reads.size) {}.asFlow()) { next.next() } }
}
