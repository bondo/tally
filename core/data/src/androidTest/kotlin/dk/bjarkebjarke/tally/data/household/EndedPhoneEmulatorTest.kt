package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.transactionPool
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-405

/**
 * M2-405 (#1895): what an ended phone leaves behind must not stop the next test. The Firestore library (27.3.0) runs
 * the transaction functions of every instance in the process on one pool of 5 threads, and a read there waits for its
 * answer with no limit. An instance terminated while it reads never gets the answer, so its thread stays taken till
 * somebody ends the read. With none free, the next transaction of any device does not start.
 */
@RunWith(AndroidJUnit4::class)
class EndedPhoneEmulatorTest {
    private val on = HouseholdsEmulatorFixture()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun theThreadsThatEndedPhonesKeepAreFreeForTheNextTest() {
        on.emulatorTest {
            val uid = on.signIn("Ann")
            repeat(transactionPool().maximumPoolSize) {
                on.withLinkedPhone("Ann", framed = true) { phone ->
                    val read = phone.link.holdToServer("/users/$uid")
                    val db = phone.session.firestore()
                    db.runTransaction { it.get(db.document("users/$uid")).exists() }
                    read.held.await()
                }
            }
            assertEquals(transactionPool().maximumPoolSize, transactionPool().activeCount) // all are kept
        }

        on.tearDown()
        on.setUp()

        on.emulatorTest {
            val uid = on.signIn("Ann")
            val db = on.session.firestore()
            val next = db.runTransaction { it.get(db.document("users/$uid")).exists() }
            assertEquals(true, withTimeoutOrNull(ENDED_MS) { next.await() })
        }
    }

    private companion object {
        const val ENDED_MS = 10_000L
    }
}
