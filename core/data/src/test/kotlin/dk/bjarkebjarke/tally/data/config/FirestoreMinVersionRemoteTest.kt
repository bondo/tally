package dk.bjarkebjarke.tally.data.config

import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

// trace: M2-372.3.1

/** M2-372.3.1: what Firestore reads it stores, so the update gate reads nothing with too little space on the phone. */
class FirestoreMinVersionRemoteTest {
    private var asked = 0

    private fun remote(bytes: Long) =
        FirestoreMinVersionRemote(
            FirestoreSession(freeSpace = { bytes }) {
                asked++
                error("no Firestore here")
            },
        )

    @Test
    fun theReadOnAFullPhoneFailsAndFirestoreIsNotAsked() =
        runTest {
            val answer = runCatching { remote(FreeSpace.LEAST - 1).fetch() }
            asked shouldBe 0
            answer.getOrThrow().isFailure shouldBe true
        }

    @Test
    fun withJustEnoughRoomFirestoreIsAsked() =
        runTest {
            runCatching { remote(FreeSpace.LEAST).fetch() }
            asked shouldBe 1
        }
}
