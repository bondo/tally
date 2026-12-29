package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-405

/**
 * M2-405 (#1895): what one [LinkedPhone] leaves behind must not stop the next test. The Firestore library (27.3.0) runs
 * the transaction functions of every instance in the process on one pool of [TRANSACTION_THREADS] threads, and a read
 * there waits for its answer with no limit. An instance terminated while it reads never gets the answer, so its thread
 * stays taken for as long as the process lives. With none free, the next transaction of any device does not start.
 */
@RunWith(AndroidJUnit4::class)
class EndedPhoneEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun phonesThatEndWhileTheirTransactionsReadLeaveTheThreadsFree() =
        on.emulatorTest {
            val uid = on.signIn("Ann")
            repeat(TRANSACTION_THREADS - 1) {
                on.withLinkedPhone("Ann", framed = true) { phone ->
                    val read = phone.link.holdToServer("/users/$uid")
                    val db = phone.session.firestore()
                    db.runTransaction(ONE_ATTEMPT) { it.get(db.document("users/$uid")).exists() }
                    read.held.await()
                }
            }
            val db = on.session.firestore()
            val next = db.runTransaction { it.get(db.document("users/$uid")).exists() }
            assertEquals(true, withTimeoutOrNull(ENDED_MS) { next.await() })
        }

    private companion object {
        /** The size of the library's pool. */
        const val TRANSACTION_THREADS = 5
        const val ENDED_MS = 10_000L
    }
}
