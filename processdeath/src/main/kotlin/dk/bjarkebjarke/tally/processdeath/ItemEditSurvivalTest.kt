package dk.bjarkebjarke.tally.processdeath

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test

/**
 * M2-65 (owner decision 7576375018 item 4, F13; ITEM-02): the open item edit sheet keeps its edited name and years
 * through rotation and through the death of the app's process; the server's item is unchanged until Save, and an
 * edit that is restored and then cancelled writes nothing.
 */
class ItemEditSurvivalTest {
    private val app = AppDriver()
    private lateinit var itemPath: String

    @Before
    fun openTheEditSheet() {
        EmulatorRest.requireRunning()
        val owner = Seed.owner()
        val listId = Seed.list(owner, "COLLECTION", LIST_NAME)
        itemPath = "lists/$listId/items/${Seed.item(owner, listId, ORIGINAL, ORIGINAL_RELEASE, ORIGINAL_RE_RELEASE)}"
        app.launchFresh()
        app.signIn(owner)
        app.clickText(LIST_NAME)
        app.clickText(ORIGINAL)
        app.text(EDIT_TITLE)
        app.typeInField(0, EDITED)
        app.typeInField(1, EDITED_RELEASE.toString())
        app.typeInField(2, EDITED_RE_RELEASE.toString())
    }

    @After
    fun restoreDevice() = app.cleanUp()

    private val edited = listOf(EDITED, EDITED_RELEASE.toString(), EDITED_RE_RELEASE.toString())

    @Test
    fun theEditedFieldsSurviveRotation() {
        app.rotateAndBack()
        app.text(EDIT_TITLE)
        assertEquals(edited, app.fieldTexts())
    }

    @Test
    fun theEditedFieldsSurviveProcessDeath() {
        val before = app.pid()
        app.killProcess()
        app.returnToTask()
        assertNotEquals("the app must run in a new process", before, app.pid())
        app.text(EDIT_TITLE)
        assertEquals(edited, app.fieldTexts())
    }

    /** Nothing is sent before Save: editing, rotating and dying leave the server's item as it was. */
    @Test
    fun theServersItemIsUnchangedUntilSave() {
        app.rotateAndBack()
        app.killProcess()
        app.returnToTask()
        app.text(EDIT_TITLE) // restored and on the screen before the server is read
        assertOriginalOnTheServer()
    }

    /** An edit restored after process death and then cancelled writes nothing. */
    @Test
    fun aRestoredEditThatIsCancelledWritesNothing() {
        app.killProcess()
        app.returnToTask()
        app.text(EDIT_TITLE)
        app.clickReachable(CANCEL)
        Thread.sleep(SETTLE_MS)
        assertOriginalOnTheServer()
    }

    /** The control: Save on the restored sheet writes the edit. */
    @Test
    fun saveOnTheRestoredSheetWritesTheEdit() {
        app.killProcess()
        app.returnToTask()
        app.text(EDIT_TITLE)
        app.clickReachable(SAVE)
        val deadline = System.currentTimeMillis() + SAVE_MS
        while (Seed.stringOf(Seed.fields(itemPath), "name") != EDITED && System.currentTimeMillis() < deadline) {
            Thread.sleep(POLL_MS)
        }
        val fields = Seed.fields(itemPath)
        assertEquals(EDITED, Seed.stringOf(fields, "name"))
        assertEquals(EDITED_RELEASE, Seed.intOf(fields, "releaseYear"))
        assertEquals(EDITED_RE_RELEASE, Seed.intOf(fields, "reReleaseYear"))
    }

    private fun assertOriginalOnTheServer() {
        val fields = Seed.fields(itemPath)
        assertEquals(ORIGINAL, Seed.stringOf(fields, "name"))
        assertEquals(ORIGINAL_RELEASE, Seed.intOf(fields, "releaseYear"))
        assertEquals(ORIGINAL_RE_RELEASE, Seed.intOf(fields, "reReleaseYear"))
    }

    private companion object {
        // The texts of app/src/main/res/values/strings.xml (en): the sheet has no resource ids.
        const val EDIT_TITLE = "Edit item"
        const val CANCEL = "Cancel"
        const val SAVE = "Save"
        const val LIST_NAME = "Survival list"
        const val ORIGINAL = "Original item"
        const val EDITED = "Edited item"
        const val ORIGINAL_RELEASE = 1990
        const val ORIGINAL_RE_RELEASE = 2005
        const val EDITED_RELEASE = 1991
        const val EDITED_RE_RELEASE = 2006
        const val SAVE_MS = 15_000L
        const val SETTLE_MS = 3_000L
        const val POLL_MS = 250L
    }
}
