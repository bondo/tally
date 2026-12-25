package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-324 SYNC-02.6 LIST-04.1 LIST-01.8

/**
 * Finding 7 of the review of refused changes, on the emulators: Ann deletes a list offline, rules that refuse it are
 * deployed meanwhile, and she comes back online. The delete is sent once more, then dropped and told of once, on the
 * denials the items use, as a new list or a rename is ([ListCommitsEmulatorTest]).
 */
@RunWith(AndroidJUnit4::class)
class ListDeleteRefusedEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val told = mutableListOf<ItemDenial>()
    private val steps = mutableListOf<PassStep>()

    /** Runs at each of the delete's steps, with how often it was reached. */
    private var atStep: suspend (PassStep, Int) -> Unit = { _, _ -> }
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) { step ->
            steps += step
            atStep(step, steps.count { it == step })
        }
    }
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        FirebaseEmulator.restoreProjectRules()
        on.tearDown()
    }

    @Test
    fun aDeleteTheRulesRefuseIsSentOnceMoreThenToldOfOnceAndTheListIsBack() =
        offline { id ->
            assertEquals(ListDeletion.Failed, deleted(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.REFUSED, PassStep.FLAG, PassStep.REFUSED), steps)
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
            assertEquals(null, on.read("lists/$id").getBoolean("deleting"))
            withTimeout(WAIT_MS) { lists.overview().first { it?.lists?.any { list -> list.id == id } == true } }
        }

    @Test
    fun aDeleteRefusedOnceIsSentAgainAndDeletesTheListUntold() =
        offline { id ->
            val refuse = atStep
            atStep = { step, times ->
                if (step == PassStep.REFUSED) FirebaseEmulator.restoreProjectRules() else refuse(step, times)
            }
            assertEquals(ListDeletion.Deleted, deleted(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.REFUSED, PassStep.FLAG, PassStep.READ), steps)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
        }

    // LIST-01.8: a newer app raised the list's version meanwhile, so the delete is not sent again.
    @Test
    fun aDeleteRefusedOnAListANewerAppWroteIsNotSentAgainButToldOf() =
        offline { id ->
            EmulatorRest.commitAsAdmin(update("lists/$id", "schemaVersion" to int(ListSchema.KNOWN_VERSION + 1)))
            assertEquals(ListDeletion.ReadOnly, deleted(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.REFUSED), steps)
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
        }

    // The read after the refusal answers that there is no list, as these rules let anyone read.
    @Test
    fun aRefusedDeleteOfAListAnotherPhoneDeletedMeanwhileIsNeitherSentAgainNorToldOf() =
        offline { id ->
            EmulatorRest.commitAsAdmin(JSONObject().put("delete", EmulatorRest.document("lists/$id")))
            assertEquals(ListDeletion.Deleted, deleted(id))
            assertEquals(listOf(PassStep.FLAG), steps)
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test
    fun aRefusedDeleteIsNotSentAgainAfterASignOut() = signedOutAtRefusal(1)

    @Test
    fun aDeleteRefusedTwiceIsNotToldOfAfterASignOut() = signedOutAtRefusal(2)

    private fun signedOutAtRefusal(refusal: Int) =
        offline { id ->
            val refuse = atStep
            atStep = { step, times ->
                if (step == PassStep.REFUSED && times == refusal) check(on.session.clear()) else refuse(step, times)
            }
            assertEquals(ListDeletion.Failed, deleted(id))
            assertEquals(List(refusal) { listOf(PassStep.FLAG, PassStep.REFUSED) }.flatten(), steps)
            assertEquals(emptyList<ItemDenial>(), told)
        }

    /** How the delete of [id] ended, once [told] has what was told of it: the collector is next on this event loop. */
    private suspend fun deleted(id: String) = withTimeout(WAIT_MS) { lists.delete(id) }.also { yield() }

    /** [block] with Ann offline and her empty list, which the server holds; back online under rules without writes. */
    private fun offline(block: suspend (id: String) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            db.waitForPendingWrites().await()
            val job = launch(start = CoroutineStart.UNDISPATCHED) { on.session.told.collect { told += it } }
            db.disableNetwork().await()
            atStep = { step, times ->
                if (step == PassStep.FLAG && times == 1) {
                    FirebaseEmulator.loadWritesDeniedRules()
                    db.enableNetwork().await()
                }
            }
            block(id) // a failure cancels the job too
            job.cancel()
        }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
