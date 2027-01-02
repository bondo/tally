package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.data.list.serverView
import dk.bjarkebjarke.tally.data.transactionPool
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-405.1

/**
 * M2-405.1: [FirestoreSession.clear] leaves none of the library's transaction threads taken, whatever was reading. One
 * session can take all five at once: the read-back after a refused item change ([serverView]) is a transaction for each
 * change, and neither "Sign out anyway" nor a sign-out by Firebase itself waits for it.
 */
@RunWith(AndroidJUnit4::class)
class EndedTransactionsEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val pool = transactionPool()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aClearFreesTheThreadsOfTheTransactionsThatReadAndStartsNoneThatWaited() {
        on.emulatorTest {
            val uid = on.signIn("Ann")
            on.withLinkedPhone("Ann") { phone ->
                val db = phone.session.firestore()
                db.document("users/$uid").get(Source.SERVER).await() // connected, so that only the reads are held
                phone.link.stall()
                repeat(pool.maximumPoolSize + WAITING) { phone.session.serverView(db, "list", "item$it") }
                assertTrue("all are taken", comesTo { pool.activeCount == pool.maximumPoolSize })
                assertTrue("the rest waits", comesTo { pool.queue.size == WAITING })

                assertTrue(phone.session.clear())

                assertTrue("none is kept", comesTo { pool.activeCount == 0 && pool.queue.isEmpty() })
            }

            val own = on.session.firestore()
            val next = own.runTransaction { it.get(own.document("users/$uid")).exists() }
            assertEquals(true, withTimeoutOrNull(FREE_MS) { next.await() })
        }
    }

    private suspend fun comesTo(state: () -> Boolean): Boolean =
        withTimeoutOrNull(FREE_MS) {
            while (!state()) delay(POLL_MS)
            true
        } ?: false

    private companion object {
        const val WAITING = 2
        const val FREE_MS = 10_000L
        const val POLL_MS = 20L
    }
}
