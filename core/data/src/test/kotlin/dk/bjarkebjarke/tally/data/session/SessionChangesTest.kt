package dk.bjarkebjarke.tally.data.session

import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

// trace: M2-411 SYNC-01.4

/** M2-411: the bar dates a second change from the session's `changes`, not from the flag, which stays as it is. */
class SessionChangesTest {
    @Test
    fun `a second change reported while one is unsent is told of`() =
        runTest {
            val session = FirestoreSession(newInstance = { error("no instance is needed") })
            session.unsent.report("items", true)
            val first = session.changes.first()
            session.unsent.report("items", true)
            session.changes.first() shouldNotBe first
        }
}
