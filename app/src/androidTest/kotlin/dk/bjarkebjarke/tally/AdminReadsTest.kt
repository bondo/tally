package dk.bjarkebjarke.tally

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-125

/**
 * M2-125 (#1228): the Firestore emulator answers a collection in pages of at most 150 documents, whatever page size is
 * asked for. The administrator's read gives the whole collection; one page or less is the negative case.
 */
@RunWith(AndroidJUnit4::class)
class AdminReadsTest {
    private val collection = "adminReads/${UUID.randomUUID()}/documents"
    private val seeded = mutableListOf<String>()

    @Before
    fun setUp() = EmulatorRest.requireRunning()

    @After
    fun tearDown() {
        if (seeded.isEmpty()) return
        val deletes = seeded.map { JSONObject().put("delete", EmulatorRest.document("$collection/$it")) }
        EmulatorRest.commitAsAdmin(*deletes.toTypedArray(), idempotent = true)
    }

    @Test
    fun aCollectionOfMoreThanOnePageIsReadWhole() {
        seed(MORE_THAN_A_PAGE)
        assertEquals(seeded.sorted(), AdminReads.ids(collection).sorted())
    }

    @Test
    fun aCollectionOfOneDocumentIsReadOnce() {
        seed(1)
        assertEquals(seeded, AdminReads.ids(collection))
    }

    private fun seed(count: Int) {
        seeded += (0 until count).map { "d$it" }
        val writes =
            seeded.map {
                JSONObject().put(
                    "update",
                    JSONObject().put("name", EmulatorRest.document("$collection/$it")).put("fields", JSONObject()),
                )
            }
        EmulatorRest.commitAsAdmin(*writes.toTypedArray(), idempotent = true)
    }

    private companion object {
        const val MORE_THAN_A_PAGE = 160
    }
}
