package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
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
// trace: M2-371 SYNC-02.6 LIST-04.1
// trace: M2-330.1 LIST-04.3 SYNC-02.6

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
    private val after: suspend (PassStep) -> Unit = { step ->
        steps += step
        atStep(step, steps.count { it == step })
    }
    private val lists by lazy {
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), afterStep = after)
    }

    /** How often a delete of [deletedReading] read the list after a denial. */
    private var reads = 0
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
            assertEquals(true, shows(id))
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

    // trace: M2-372.2 SYNC-01.5
    @Test
    fun aRefusedDeleteIsNotSentAgainButToldOfOnAFullPhone() =
        offline { id ->
            val refuse = atStep
            atStep = { step, times ->
                if (step == PassStep.REFUSED) on.sessions.freeSpace = { 0 } else refuse(step, times)
            }
            assertEquals(ListDeletion.Failed, deleted(id))
            assertEquals(listOf(PassStep.FLAG, PassStep.REFUSED), steps)
            assertEquals(listOf(ItemDenial.noRoom(id, null)), told)
            assertEquals(null, on.read("lists/$id").getBoolean("deleting"))
            on.sessions.freeSpace = { Long.MAX_VALUE } // the server answers the overview only then (M2-372.3)
            assertEquals(true, shows(id))
        }

    // trace: M2-372.2 SYNC-01.5
    @Test // the flag of a shared list is a transaction, never queued, but the pages that follow it are queued writes
    fun aDeleteOfASharedListIsRefusedAndToldOfOnAFullPhone() =
        offline(asMember = true) { id ->
            FirebaseEmulator.restoreProjectRules()
            on.sessions.freeSpace = { 0 }
            assertEquals(ListDeletion.Failed, deleted(id))
            assertEquals(emptyList<PassStep>(), steps)
            assertEquals(listOf(ItemDenial.noRoom(id, null)), told)
            assertEquals(null, on.read("lists/$id").getBoolean("deleting"))
        }

    // R1-01 of #1623: what the user changed on the list in that time would be lost with the second send.
    @Test
    fun theListIsNotShownBetweenTheRefusalsOfItsDelete() = hiddenBetweenTheRefusals(asMember = false)

    @Test // R2-02 of #1623
    fun aListAnotherMemberSharedIsNotShownBetweenTheRefusalsOfItsDelete() = hiddenBetweenTheRefusals(asMember = true)

    private fun hiddenBetweenTheRefusals(asMember: Boolean) =
        offline(asMember) { id ->
            val refuse = atStep
            val shown = mutableListOf<Boolean>()
            atStep = { step, times -> if (step == PassStep.REFUSED) shown += shows(id) else refuse(step, times) }
            assertEquals(ListDeletion.Failed, deleted(id))
            assertEquals(listOf(false, false), shown)
            assertEquals(true, shows(id))
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
        }

    @Test // M2-330.1: a shared list's delete does not wait for the connection to be sent again
    fun aRefusedDeleteOfASharedListNeedsAConnectionWhenThatIsLostDuringTheCheck() =
        offline(asMember = true) { id ->
            assertEquals(ListDeletion.NeedsConnection, deletedReading(id, shared = true) { failed() })
            assertEquals(emptyList<PassStep>(), steps)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(1, reads)
            assertEquals(true, shows(id))
        }

    @Test // M2-330.1
    fun aDeleteOfASharedListRefusedOnceIsSentAgainAndDeletesTheListUntold() =
        offline(asMember = true) { id ->
            atStep = { step, _ -> if (step == PassStep.REFUSED) FirebaseEmulator.restoreProjectRules() }
            assertEquals(ListDeletion.Deleted, deleted(id))
            assertEquals(listOf(PassStep.REFUSED, PassStep.FLAG, PassStep.READ), steps)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
        }

    @Test // M2-330.1: the one sent again is still of the list as it was at the first
    fun aDeleteOfASharedListChangedAfterItsRefusalIsNotSentAgainButToldOf() =
        offline(asMember = true) { id ->
            val changed = JSONObject().put("timestampValue", "2026-01-01T00:00:00Z")
            atStep = { step, times ->
                if (step == PassStep.REFUSED && times == 1) {
                    EmulatorRest.commitAsAdmin(update("lists/$id", "updatedAt" to changed))
                    FirebaseEmulator.restoreProjectRules()
                }
            }
            assertEquals(ListDeletion.Failed, deleted(id))
            assertEquals(listOf(PassStep.REFUSED, PassStep.REFUSED), steps)
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
            assertEquals(null, on.read("lists/$id").getBoolean("deleting"))
        }

    @Test // M2-330.1
    fun aRefusedDeleteOfASharedListIsNotToldOfToAUserSignedOutDuringTheCheck() =
        offline(asMember = true) { id ->
            val ended = deletedReading(id, shared = true) { failed().also { on.auth.signOut() } }
            assertEquals(ListDeletion.Failed, ended)
            assertEquals(emptyList<PassStep>() to emptyList<ItemDenial>(), steps to told)
        }

    @Test // M2-330.1: the list is still there, so what was refused of it before is told of too
    fun aRefusedRenameIsToldOfThoughTheSharedListWasThenDeletedInVain() =
        offline(asMember = true) { id ->
            assertEquals(ListRename.Renamed, lists.rename(id, "Movies"))
            assertEquals(ListDeletion.Failed, deleted(id))
            followed()
            assertEquals(List(2) { ItemDenial(id, null, DeniedWrite.Rejected) }, told)
        }

    @Test // M2-330.1
    fun aRefusedRenameOfASharedListDeletedSinceIsNotToldOf() =
        offline(asMember = true) { id ->
            FirebaseEmulator.loadShortListNameRules()
            val ended = TaskCompletionSource<Unit>()
            val commits =
                ListCommits(on.session, on.auth, {}) { store, list ->
                    ended.task.onSuccessTask { _ -> on.session.serverList(store, list) }
                }
            val lists = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), commits) {}
            assertEquals(ListRename.Renamed, lists.rename(id, "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1)))
            assertEquals(ListDeletion.Deleted, withTimeout(WAIT_MS) { lists.delete(id) })
            ended.setResult(Unit)
            followed()
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test
    fun theListIsShownAfterASignOutThoughTheFollowingOfItsRefusedDeleteNeverEnded() =
        offline { id ->
            val refuse = atStep
            val refused = CompletableDeferred<Unit>()
            atStep = { step, times ->
                refuse(step, times)
                if (step == PassStep.REFUSED) refused.complete(Unit).also { awaitCancellation() }
            }
            val delete = launch { lists.delete(id) }
            withTimeout(WAIT_MS) { refused.await() }
            on.signIn("Ann") // clears the session first, as a sign-out does
            assertEquals(true, shows(id))
            delete.cancel()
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

    @Test // M2-371: the connection drops as the second refusal is checked, and comes back
    fun aDeleteRefusedTwiceIsToldOfThoughTheConnectionDroppedDuringTheCheck() =
        offline { id ->
            assertEquals(ListDeletion.Failed, deletedReading(id) { if (it == 2) cut() else null })
            assertEquals(listOf(PassStep.FLAG, PassStep.REFUSED, PassStep.FLAG, PassStep.REFUSED), steps)
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
            assertEquals(3, reads)
            assertEquals(true, shows(id))
        }

    @Test // M2-371: as the first one is checked, and the rules allow the delete by then
    fun aDeleteRefusedOnceIsSentAgainThoughTheConnectionDroppedDuringTheCheck() =
        offline { id ->
            val dropped = { FirebaseEmulator.restoreProjectRules().let { cut() } }
            assertEquals(ListDeletion.Deleted, deletedReading(id) { if (it == 1) dropped() else null })
            assertEquals(listOf(PassStep.FLAG, PassStep.REFUSED, PassStep.FLAG, PassStep.READ), steps)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
        }

    @Test // M2-371: nothing is known of the list then, so the delete is not sent again
    fun aRefusedDeleteWhoseChecksAllFailWithoutADenialIsToldOfAsNotSaved() =
        offline { id ->
            assertEquals(ListDeletion.Failed, deletedReading(id) { failed() })
            assertEquals(listOf(PassStep.FLAG, PassStep.REFUSED), steps)
            assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
            assertEquals(READ_TRIES, reads)
        }

    @Test // M2-371
    fun aRefusedDeleteIsNotCheckedAgainForAUserSignedOutSinceTheConnectionDropped() =
        offline { id ->
            val ended = deletedReading(id) { failed().also { on.auth.signOut() } }
            assertEquals(ListDeletion.Left, ended)
            assertEquals(listOf(PassStep.FLAG), steps)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(1, reads)
        }

    @Test // M2-371: another phone flagged the list meanwhile, so the refused delete goes on as that one
    fun aRefusedDeleteOfAListAnotherPhoneIsDeletingFinishesThatDelete() =
        offline { id ->
            EmulatorRest.commitAsAdmin(update("lists/$id", "deleting" to JSONObject().put("booleanValue", true)))
            val ended = deletedReading(id) { FirebaseEmulator.restoreProjectRules().let { null } }
            assertEquals(ListDeletion.Deleted, ended)
            assertEquals(listOf(PassStep.FLAG, PassStep.READ), steps)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
        }

    // M2-371: the server holds the flag here, so the delete is not refused: the next start ends it.
    @Test
    fun aDeleteWhoseFlagWasTakenIsLeftUntoldWhenTheConnectionDropsAsADeniedStepIsChecked() =
        offline { id ->
            atStep = { step, _ ->
                if (step == PassStep.FLAG) db.enableNetwork().await()
                if (step == PassStep.READ) FirebaseEmulator.loadWritesDeniedRules()
            }
            assertEquals(ListDeletion.Left, deletedReading(id) { failed() })
            assertEquals(listOf(PassStep.FLAG, PassStep.READ), steps)
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(1, reads)
        }

    /** As [deleted], but the [reads]th read of the list after a denial answers what [answer] says, if not null. */
    private suspend fun deletedReading(
        id: String,
        shared: Boolean = false,
        answer: (Int) -> Task<DocumentSnapshot>?,
    ): ListDeletion {
        val list = on.session.list(id)
        val read = { answer(++reads) ?: list.get(Source.SERVER) }
        val uid = checkNotNull(on.auth.currentUser).uid
        val delete = ListDelete(list, uid, on.session, on.auth, after, read)
        return withTimeout(WAIT_MS) { delete.run(if (shared) on.read("lists/$id") else null) }.also { yield() }
    }

    /** A read that failed as with no connection. */
    private fun failed(): Task<DocumentSnapshot> = Tasks.forException(NewListItemsEmulatorTest.OFFLINE)

    /** The connection drops, so the read that follows fails; it is back once that one has failed. */
    private fun cut(): Task<DocumentSnapshot> {
        val phone = db
        phone.disableNetwork()
        return phone.document("lists/none").get(Source.SERVER).addOnCompleteListener { phone.enableNetwork() }
    }

    /** Whether the overview has the list [id], once the server has answered it. */
    private suspend fun shows(id: String): Boolean =
        withTimeout(WAIT_MS) { lists.overview().filterNotNull().first { it.answered } }.lists.any { it.id == id }

    /** What was refused is followed, and [told] of. */
    private suspend fun followed() = withTimeout(WAIT_MS) { on.session.awaitRefusedChanges() }.also { yield() }

    /** How the delete of [id] ended, once [told] has what was told of it: the collector is next on this event loop. */
    private suspend fun deleted(id: String) = withTimeout(WAIT_MS) { lists.delete(id) }.also { yield() }

    /**
     * [block] with Ann offline and her empty list, which the server holds; back online under rules without writes.
     * [asMember]: she shared the list, and it is Bob who deletes it: online, as that needs a connection (M2-330.1).
     */
    private fun offline(
        asMember: Boolean = false,
        block: suspend CoroutineScope.(id: String) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        db.waitForPendingWrites().await()
        if (asMember) {
            val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
            assertEquals(ListSharing.Done, lists.share(id))
            on.signIn("Bob")
            on.households.join(code)
            assertEquals(true, shows(id)) // also in his phone's copy, for the delete
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { on.session.told.collect { told += it } }
        if (asMember) {
            FirebaseEmulator.loadWritesDeniedRules()
        } else {
            db.disableNetwork().await()
            atStep = { step, times ->
                if (step == PassStep.FLAG && times == 1) {
                    FirebaseEmulator.loadWritesDeniedRules()
                    db.enableNetwork().await()
                }
            }
        }
        block(id) // a failure cancels the job too
        job.cancel()
    }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
