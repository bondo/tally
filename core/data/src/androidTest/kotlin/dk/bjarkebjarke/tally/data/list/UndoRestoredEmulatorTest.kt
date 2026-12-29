package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-128.4.2.2.7 SYNC-01.2 ITEM-03.1

/**
 * M2-128.4.2.2.7 on the emulators, with the steps of [NewListOpenEmulatorTest]: the Undo of a removal, both refused
 * with their new list, finds its item on the server, there without the tick or name it had when it was removed.
 */
@RunWith(AndroidJUnit4::class)
class UndoRestoredEmulatorTest {
    private val open = NewListOpenEmulatorTest()
    private val new get() = open.new
    private val db get() = new.on.session.firestore()

    @Before
    fun setUp() = open.setUp()

    @After
    fun tearDown() = open.tearDown()

    // trace: M2-128.4.2.2.7 SYNC-01.3 ITEM-03.1
    // trace: M2-389
    // The phone's copy has Milk ticked and with its new name, but only by the older Save. The server refuses that, and
    // nobody is told, as Milk was removed after it: the Undo sent both once more.
    @Test
    fun anUndoKeepsATickAndANameThatTheCopyHasOnlyByAnOlderSaveTheServerRefuses() =
        open.withAnOlderTickOnItsWay(
            untick = false,
            name = "Oat milk",
            tick = { id, milk -> open.saved(id, milk, "Oat milk", true) },
        ) { id, shown, undone ->
            open.milkRead(id)
            assertEquals("Oat milk" to true, open.copied(id)?.run { name to have })
            val restored = TaskCompletionSource<Unit>()
            new.check = { restored.task } // what a refused change waits for, so none is sent again under these rules
            undone.setResult(Unit)
            open.until {
                new.on.session
                    .cachedList(id)
                    ?.haveCount == 2
            } // both ticks are queued
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                db.enableNetwork().await()
                db.waitForPendingWrites().await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            restored.setResult(Unit)
            open.sent(id, listOf("Oat milk"), have = 1)
            val back = listOf("Oat milk" to true)
            withTimeout(WAIT_MS) {
                shown.first { list -> (list as? OpenList.Open)?.items?.map { it.name to it.have } == back }
            }
        }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
