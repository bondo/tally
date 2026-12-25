package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// trace: M2-260.1

/**
 * The Firestore emulator compiles a rules file each time it is sent one (about 0.3 s for the project's), and nearly
 * every emulator test sends the project's rules before it starts. [RulesLoads] sends a text only when the emulator
 * may hold another one.
 */
class RulesLoadsTest {
    private val loads = RulesLoads()
    private val sent = mutableListOf<String>()

    private fun load(
        rules: String,
        port: Int = PORT,
    ) = loads.load(port, rules) { sent += "$port:$rules" }

    private fun fail(
        rules: String,
        port: Int = PORT,
    ) = assertThrows(AssertionError::class.java) { loads.load(port, rules) { throw AssertionError("no answer") } }

    @Test
    fun theRulesTheEmulatorHoldsAreNotSentAgain() {
        repeat(3) { load("project") }
        assertEquals(listOf("$PORT:project"), sent)
    }

    @Test
    fun otherRulesAreSentAndSoAreTheEarlierOnesAfterThem() {
        listOf("project", "denied", "denied", "project").forEach { load(it) }
        assertEquals(listOf("project", "denied", "project").map { "$PORT:$it" }, sent)
    }

    @Test
    fun aFailedSendOfTheSameTextIsSentNextTime() {
        fail("project")
        load("project")
        assertEquals(listOf("$PORT:project"), sent)
    }

    @Test
    fun afterAFailedSendOfOtherRulesTheEarlierOnesAreSentAgain() {
        load("project")
        fail("denied") // the emulator may have taken it before the call failed
        load("project")
        assertEquals(listOf("$PORT:project", "$PORT:project"), sent)
    }

    @Test
    fun eachEmulatorPortIsItsOwn() {
        load("project")
        load("project", OTHER_PORT)
        fail("denied", OTHER_PORT)
        load("project")
        assertEquals(listOf("$PORT:project", "$OTHER_PORT:project"), sent)
    }

    private companion object {
        const val PORT = 8080
        const val OTHER_PORT = 1
    }
}
