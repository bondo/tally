package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// trace: M2-228
class CreateFactsTest {
    @Test
    fun readsTheFirestoreWarningsFromTheGivenTimeOn() {
        assertEquals("logcat -d -v brief -T 12.005 Firestore:W *:S", firestoreLogSince(12_005))
    }

    @Test
    fun saysTheLogAndTheServerStateOnALineEach() {
        val log = "--------- beginning of main\nW/Firestore( 1): create household: ABORTED\n\n"
        assertEquals(
            "create log: W/Firestore( 1): create household: ABORTED\nserver: name=present",
            createFacts(log, "name=present"),
        )
    }

    @Test
    fun anEmptyLogSaysSo() {
        assertEquals("create log: no Firestore warning\nserver: x", createFacts("--------- beginning of main\n", "x"))
    }

    @Test
    fun theCreatesOwnLineSurvivesALongLogAndTheLineStaysShort() {
        val noise = "W/Firestore( 1): " + "n".repeat(400)
        val log = "$noise\nW/Firestore( 1): create household: PERMISSION_DENIED\n$noise"
        val line = createFacts(log, "x").lineSequence().first()
        assertTrue(line.startsWith("create log: W/Firestore( 1): create household: PERMISSION_DENIED | "), line)
        assertTrue(line.length <= 300, line)
    }

    @Test
    fun aLongServerStateStaysOneShortLine() {
        val facts = createFacts("", "not read: first\nsecond " + "s".repeat(400))
        assertEquals(2, facts.lines().size, facts)
        assertTrue(facts.lines().last().startsWith("server: not read: first second s"), facts)
        assertTrue(facts.lines().last().length <= 300, facts)
    }

    @Test
    fun aWarningThatTheShortLineCutsIsStillBelowIt() {
        val long = "W/Firestore( 1): " + "n".repeat(300)
        val facts = createFacts("$long\nW/Firestore( 1): the late one\n", "x")
        assertEquals(
            listOf("server: x", "firestore log:", long, "W/Firestore( 1): the late one"),
            facts.lines().drop(1),
        )
    }

    @Test
    fun theWholeLogKeepsTheNewestWhenItIsTooLong() {
        val old = "W/Firestore( 1): old " + "o".repeat(5_000)
        val facts = createFacts("$old\nW/Firestore( 1): newest\n", "x")
        assertTrue(facts.endsWith("\nW/Firestore( 1): newest"), facts.takeLast(100))
        assertTrue(facts.length < 4_700, "${facts.length}")
    }

    @Test
    fun namesWhichCreateMessageTheScreenShows() {
        assertEquals("screen says create failed", createMessageFact(true, false, false))
        assertEquals("screen says needs connection", createMessageFact(false, true, false))
        assertEquals("screen says already in a household", createMessageFact(false, false, true))
        assertEquals("screen shows no create message", createMessageFact(false, false, false))
    }
}
