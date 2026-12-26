package dk.bjarkebjarke.tally.data.household

import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Invites
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

// trace: M2-101
class FirestoreInviteCountTest {
    private class Wire(
        vararg commits: Committed,
        var checkFails: Boolean = false,
        var window: InviteWindow = InviteWindow(null, null),
    ) : InviteWire {
        private val answers = commits.toMutableList()
        val server = mutableSetOf<String>()
        val shapes = mutableListOf<Boolean>()

        override suspend fun commit(
            householdId: String,
            code: String,
            invite: Map<String, Any?>,
            opensWindow: Boolean,
        ): Committed {
            shapes += opensWindow
            return answers.removeAt(0).also { if (it == Committed.Done) server += code }
        }

        override suspend fun written(code: String): Boolean? = if (checkFails) null else code in server

        override suspend fun window(householdId: String) = window
    }

    private fun write(wire: Wire) =
        runBlocking { FirestoreInviteCount(wire) { NOW }.write("h", CODE, emptyMap(), true) }

    @Test
    fun `a commit that worked is a created invite`() {
        write(Wire(Committed.Done)) shouldBe InviteResult.Created(CODE)
    }

    @Test
    fun `a commit the server took but failed to answer for is a created invite and is not sent again`() {
        val wire = Wire(Committed.Failed(LOST)).also { it.server += CODE }
        write(wire) shouldBe InviteResult.Created(CODE)
        wire.shapes shouldBe listOf(true)
    }

    @Test
    fun `the same when the answer of the second shape is lost after a denial of the first`() {
        val wire = Wire(Committed.Denied, Committed.Failed(LOST)).also { it.server += CODE }
        write(wire) shouldBe InviteResult.Created(CODE)
        wire.shapes shouldBe listOf(true, false)
    }

    @Test
    fun `a commit that failed with nothing written still fails with its error`() {
        shouldThrow<IllegalStateException> { write(Wire(Committed.Failed(LOST))) } shouldBe LOST
    }

    @Test
    fun `a failed check of the invite leaves the failure of the commit`() {
        val wire = Wire(Committed.Failed(LOST), checkFails = true).also { it.server += CODE }
        shouldThrow<IllegalStateException> { write(wire) } shouldBe LOST
    }

    @Test
    fun `two denials after the server took the batch, a resend denied as an update, are a created invite`() {
        val wire = Wire(Committed.Denied, Committed.Denied).also { it.server += CODE }
        write(wire) shouldBe InviteResult.Created(CODE)
        wire.shapes shouldBe listOf(true, false)
    }

    @Test
    fun `a held last invite of the window is created and not the limit`() {
        val window = InviteWindow(Invites.CAP.toLong(), NOW - 1_000)
        val wire = Wire(Committed.Denied, Committed.Denied, window = window).also { it.server += CODE }
        write(wire) shouldBe InviteResult.Created(CODE)
    }

    // trace: M2-378 HH-02.4
    @Test
    fun `two denials with nothing held are a refusal`() {
        val wire = Wire(Committed.Denied, Committed.Denied)
        write(wire) shouldBe InviteResult.Refused
        wire.shapes shouldBe listOf(true, false)
    }

    @Test
    fun `two denials with the invite unreadable are a failure, and the limit still shows`() {
        val start = NOW - 1_000
        val wire =
            Wire(
                Committed.Denied,
                Committed.Denied,
                checkFails = true,
                window = InviteWindow(Invites.CAP.toLong(), start),
            )
        write(wire) shouldBe InviteResult.LimitReached(start + Invites.WINDOW_MS)
    }

    // trace: M2-378 HH-02.4
    @Test
    fun `two denials with the invite unreadable and room in the window are a refusal`() {
        val window = InviteWindow(Invites.CAP - 1L, NOW - 1_000)
        val wire = Wire(Committed.Denied, Committed.Denied, checkFails = true, window = window)
        write(wire) shouldBe InviteResult.Refused
    }

    @Test
    fun `two denials with a full window are the limit`() {
        val start = NOW - 1_000
        val wire = Wire(Committed.Denied, Committed.Denied, window = InviteWindow(Invites.CAP.toLong(), start))
        write(wire) shouldBe InviteResult.LimitReached(start + Invites.WINDOW_MS)
    }

    private companion object {
        const val CODE = "code"
        const val NOW = 1_700_000_000_000L
        val LOST = IllegalStateException("lost")
    }
}
