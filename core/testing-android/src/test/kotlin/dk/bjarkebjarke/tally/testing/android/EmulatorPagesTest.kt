package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// trace: M2-120.3

/**
 * M2-125 (#1228) in the shared helper: the Firestore emulator answers a collection in pages, so every next page token
 * is followed. The JSON around it is Android's, a stub here: the instrumented test reads real pages.
 */
class EmulatorPagesTest {
    private val asked = mutableListOf<String>()

    private fun everyPage(vararg pages: Pair<List<String>, String>): List<String> =
        EmulatorAdminReads.everyPage { token ->
            asked += token
            pages[asked.size - 1]
        }

    @Test
    fun eachNextPageIsAskedForWithTheTokenOfTheOneBeforeIt() {
        val all = everyPage(listOf("a", "b") to "t1", listOf("c") to "t2", listOf("d") to "")

        assertEquals(listOf("a", "b", "c", "d"), all)
        assertEquals(listOf("", "t1", "t2"), asked)
    }

    @Test
    fun aPageWithoutATokenIsTheOnlyOneRead() {
        assertEquals(listOf("a"), everyPage(listOf("a") to ""))
        assertEquals(listOf(""), asked)
    }

    @Test
    fun anEmptyPageWithATokenDoesNotEndTheRead() {
        assertEquals(listOf("a"), everyPage(emptyList<String>() to "t1", listOf("a") to ""))
    }

    @Test
    fun aPageThatFailsFailsTheReadWhole() {
        val error =
            assertThrows(IllegalStateException::class.java) {
                EmulatorAdminReads.everyPage<String> { token ->
                    check(token.isEmpty()) { "Reading failed: HTTP 500" }
                    listOf("a") to "t1"
                }
            }

        assertEquals("Reading failed: HTTP 500", error.message)
    }

    @Test
    fun theTokenIsEncodedIntoThePagePathAndTheFirstPageHasNone() {
        assertEquals("lists?pageSize=1000", EmulatorAdminReads.pagePath("lists", ""))
        assertEquals("lists?pageSize=1000&pageToken=a%2Bb%2Fc%3D%26", EmulatorAdminReads.pagePath("lists", "a+b/c=&"))
    }
}
