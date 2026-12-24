package dk.bjarkebjarke.tally.processdeath

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * M2-65 (owner decision 7576375018 item 4, F13; LIST-02): the create-list dialog keeps the typed name and the chosen
 * type through rotation and through the death of the app's process, and makes no list until Create is tapped,
 * and exactly one after it (a rotation does not send it again).
 */
class CreateListSurvivalTest {
    private val app = AppDriver()
    private lateinit var owner: SeededOwner
    private lateinit var listsBefore: Set<String>

    @Before
    fun openCreateList() {
        EmulatorRest.requireRunning()
        owner = Seed.owner()
        listsBefore = Seed.listIds(owner)
        app.launchFresh()
        app.signIn(owner)
        app.clickText(CREATE_LIST)
        app.typeInField(0, NAME)
        app.clickText(COLLECTION)
    }

    @After
    fun restoreDevice() = app.cleanUp()

    @Test
    fun theNameAndTypeSurviveRotation() {
        app.rotateAndBack()
        assertEquals(listOf(NAME), app.fieldTextsAfterRecreate())
        assertTrue("Collection must still be chosen", app.isChosen(COLLECTION))
        assertFalse("Plain list must not be chosen", app.isChosen(PLAIN))
    }

    @Test
    fun theNameAndTypeSurviveProcessDeath() {
        val before = app.pid()
        app.killProcess()
        app.returnToTask()
        assertNotEquals("the app must run in a new process", before, app.pid())
        assertEquals(listOf(NAME), app.fieldTextsAfterRecreate())
        assertTrue("Collection must still be chosen", app.isChosen(COLLECTION))
        assertFalse("Plain list must not be chosen", app.isChosen(PLAIN))
    }

    /** Typing, choosing, rotating and dying send nothing. */
    @Test
    fun noListExistsUntilCreateIsTapped() {
        app.rotateAndBack()
        app.killProcess()
        app.returnToTask()
        app.text(COLLECTION) // restored and on the screen before the server is read
        assertEquals(emptySet<String>(), Seed.listIds(owner) - listsBefore)
    }

    /** Exactly one list after Create, with the typed name and the chosen type; a rotation sends nothing more. */
    @Test
    fun createMakesExactlyOneListAndARotationDoesNotSendItAgain() {
        app.killProcess()
        app.returnToTask()
        app.clickText(CREATE)
        val created = awaitNewLists()
        assertEquals(1, created.size)
        val fields = Seed.fields("lists/${created.single()}")
        assertEquals(NAME, Seed.stringOf(fields, "name"))
        assertEquals("COLLECTION", Seed.stringOf(fields, "kind"))
        app.rotateAndBack()
        Thread.sleep(SETTLE_MS)
        assertEquals(created, Seed.listIds(owner) - listsBefore)
    }

    private fun awaitNewLists(): Set<String> {
        val deadline = System.currentTimeMillis() + CREATE_MS
        var created = Seed.listIds(owner) - listsBefore
        while (created.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(POLL_MS)
            created = Seed.listIds(owner) - listsBefore
        }
        return created
    }

    private companion object {
        // The texts of app/src/main/res/values/strings.xml (en): the dialog has no resource ids.
        const val CREATE_LIST = "Create list"
        const val CREATE = "Create"
        const val COLLECTION = "Collection"
        const val PLAIN = "Plain list"
        const val NAME = "Survival list"
        const val CREATE_MS = 15_000L
        const val SETTLE_MS = 3_000L
        const val POLL_MS = 250L
    }
}
