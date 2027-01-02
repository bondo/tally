package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.account.FirestoreNameState
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.data.list.FirestorePinnedLists
import dk.bjarkebjarke.tally.data.list.str
import dk.bjarkebjarke.tally.data.list.update
import dk.bjarkebjarke.tally.data.session.ROOM_MS
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-372.3.1

/**
 * M2-372.3.1 on the emulators: Ann comes back to Tally online, with too little space left by
 * [dk.bjarkebjarke.tally.data.TestSessions.freeSpace], and nothing listens to her own doc any more. Firestore writes
 * when a listener starts, so until there is room the doc is read from the phone's copy.
 */
@RunWith(AndroidJUnit4::class)
class FullPhoneOwnDocEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val names by lazy { FirestoreProfileRepository(on.session, on.auth) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private fun space(bytes: Long) {
        on.sessions.freeSpace = { bytes }
    }

    /** The name in the phone's copy of the doc at [path]. */
    private suspend fun copiedName(path: String) =
        on.session
            .firestore()
            .document(path)
            .get(Source.CACHE)
            .await()["name"]

    @Test
    fun theOwnDocComesFromTheCopyOnAFullPhoneAndIsFollowedOnceThereIsRoom() =
        on.emulatorTest {
            val own = "users/${on.signIn("Ann")}"
            space(FreeSpace.LEAST - 1)
            EmulatorRest.commitAsAdmin(update(own, "name" to str("Annie")), idempotent = true)
            val shown = MutableStateFlow<String?>(null)
            val screen = launch { names.savedName().collect { shown.value = it } }
            withTimeout(WAIT_MS) { shown.first { it != null } }
            assertNull(withTimeoutOrNull(3 * ROOM_MS) { shown.first { it != "Ann" } })
            assertEquals("Ann", copiedName(own)) // no listener brought the server's
            assertTrue(FirestoreNameState(on.session, on.auth).saved().first()) // the name gate lets her in
            space(FreeSpace.LEAST)
            withTimeout(WAIT_MS) { shown.first { it == "Annie" } }
            screen.cancel()
        }

    /** Signed in on a full phone: a wait for room would show nothing at all, and say nothing. */
    @Test
    fun anOwnDocThatTheCopyDoesNotKnowIsListenedToAtOnce() =
        on.emulatorTest {
            on.signIn("Ann")
            on.signIn("Ann") // over an empty copy now
            space(FreeSpace.LEAST - 1)
            assertEquals("Ann", withTimeout(WAIT_MS) { names.savedName().first() })
        }

    /** Back at the name step: the server had said that there is no such doc, and the copy holds that. */
    @Test
    fun anOwnDocThatTheCopyHoldsAsNotThereGivesNoName() =
        on.emulatorTest {
            val own = "users/${on.signIn("Ann")}"
            val delete = JSONObject().put("delete", EmulatorRest.document(own))
            EmulatorRest.commitAsAdmin(delete, idempotent = true)
            val gate = FirestoreNameState(on.session, on.auth)
            withTimeout(WAIT_MS) { gate.saved().first { !it } } // in the copy now
            space(FreeSpace.LEAST - 1)
            assertFalse(withTimeout(WAIT_MS) { gate.saved().first() })
        }

    /** R1-03 of #1989, with M2-372.1.1: no name is saved while nothing follows the doc, and the step can say why. */
    @Test
    fun aNameTypedAfterAReturnToTheNameStepIsRefusedAndOpensTheGateOnceThereIsRoom() =
        on.emulatorTest {
            on.signIn("Ann", nameSaved = false)
            space(FreeSpace.LEAST - 1)
            val passed = MutableStateFlow<Boolean?>(null)
            val gate = launch { FirestoreNameState(on.session, on.auth).saved().collect { passed.value = it } }
            assertEquals(false, withTimeout(WAIT_MS) { passed.first { it != null } })
            assertEquals(NameSaving.NoRoom, names.saveName("Ann"))
            space(FreeSpace.LEAST)
            assertEquals(NameSaving.Queued, names.saveName("Ann"))
            withTimeout(WAIT_MS) { passed.first { it == true } }
            gate.cancel()
        }

    /** A pin not sent before the app was closed: no listener has told of it since. */
    @Test
    fun anUnsentPinInTheCopyCountsAsUnsentOnAFullPhoneToo() =
        on.emulatorTest {
            on.signIn("Ann")
            val pins = FirestorePinnedLists(on.session, on.auth)
            on.session
                .firestore()
                .disableNetwork()
                .await()
            val list = "a".repeat(20)
            assertEquals(Pinning.Sent, pins.pin(list))
            assertFalse(on.session.unsentChangesSeen())
            space(FreeSpace.LEAST - 1)
            assertEquals(setOf(list), pins.pinned().first())
            assertTrue(on.session.unsentChangesSeen())
        }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
