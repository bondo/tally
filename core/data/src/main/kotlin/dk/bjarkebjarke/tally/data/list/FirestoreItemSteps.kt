package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.NONE
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.NewItem
import dk.bjarkebjarke.tally.data.shape.Sentinel
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.HistoryStep
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemSteps
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenHistory
import dk.bjarkebjarke.tally.domain.list.StepPlan
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import java.time.Instant

/** What a write does to [item], the phone's copy it was planned on: [change], which [undoes] or [redoes] a step. */
internal class Made(
    val item: ListItem?,
    val change: HistoryChange,
    val undoes: String? = null,
    val redoes: String? = null,
)

/**
 * [ItemSteps] over Firestore (M3-04.1): [commit] notes each item write of [FirestoreItems] in the session's
 * [OpenHistory] of its list, and a tap plans the reverse there and sends it as the same batches ([ItemCommits], which
 * tells it of denials). What the history needs in order comes on the main thread, as Firestore's callbacks do: the
 * snapshots, the answer of the copy that settles a write, and the read a tap plans on, so nothing comes between that
 * read and the batch.
 */
internal class FirestoreItemSteps(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val commits: ItemCommits,
) : ItemSteps {
    override suspend fun undo(listId: String) = tap(listId, redo = false)

    override suspend fun redo(listId: String) = tap(listId, redo = true)

    override fun offered(listId: String) = session.histories.offered(listId)

    override fun close(listId: String) = session.histories.end(listId)

    /**
     * [ItemCommits.commit] of [batch], with [made] noted first when the list was opened, and the copy asked for the
     * item at once after. A throw, on the instance a sign-out terminated, ends the history: it holds an unsent write.
     */
    fun commit(
        listId: String,
        batch: ItemBatch,
        fields: Map<String, Any?>,
        uid: String,
        made: Made,
    ) {
        val history = session.histories.of(uid, listId) ?: return commits.commit(listId, batch, fields, uid)
        val itemId = batch.change.itemId
        val id = history.note(itemId, made.item, made.change, made.undoes, made.redoes)
        try {
            commits.commit(listId, batch, fields, uid, Noted(history, id))
            session
                .items(listId)
                .document(itemId)
                .get(Source.CACHE)
                .addOnCompleteListener { history.settled(id) }
        } catch (terminated: IllegalStateException) {
            session.histories.end(listId)
            throw terminated
        }
    }

    /** One step, planned again when a write of mine, or the denial of one, came while the copy was read. */
    private suspend fun tap(
        listId: String,
        redo: Boolean,
    ): ItemStep {
        val uid = auth.currentUser?.uid
        var answer: ItemStep? = null
        while (answer == null) {
            val history = session.histories.of(uid, listId)
            history?.quiet?.first { it }
            val list = uid?.let { session.cachedList(listId) }
            val step = history?.stacks()?.next(redo)
            answer =
                when {
                    uid == null || list == null -> {
                        ItemStep.Failed
                    }

                    !list.editable -> {
                        ItemStep.ReadOnly
                    }

                    step == null -> {
                        ItemStep.Nothing
                    }

                    else -> {
                        val read = started { session.items(listId).document(step.last.itemId).get(Source.CACHE) }
                        read
                            .continueWith { copy ->
                                val same = session.histories.of(uid, listId) === history && history.quiet.value
                                if (same && history.stacks().next(redo) == step) {
                                    val doc = if (copy.isSuccessful) copy.result.takeIf { it.exists() } else null
                                    history.take(step, redo, list, doc, uid)
                                } else {
                                    null
                                }
                            }.await()
                    }
                }
        }
        return answer
    }

    private fun OpenHistory.take(
        step: HistoryStep,
        redo: Boolean,
        list: TallyList,
        doc: DocumentSnapshot?,
        uid: String,
    ): ItemStep {
        val item = doc?.let(::item)
        val plan = plan(step, item, doc?.let(::addedAt), list.itemCount)
        val name = name(step.last.itemId)
        return when (plan) {
            is StepPlan.Write -> {
                val made = Made(item, plan.change, step.id.takeIf { !redo }, step.id.takeIf { redo })
                queued(ItemStep.Done(plan.change, name), ItemStep.Failed) {
                    commit(list.id, plan.batch, payload(plan), uid, made)
                }
            }

            StepPlan.ChangedSince -> {
                ItemStep.ChangedSince(name)
            }

            StepPlan.ListFull -> {
                ItemStep.ListFull
            }

            StepPlan.NotKnown -> {
                ItemStep.Failed // not from an OpenHistory, whose notes always answer
            }
        }
    }

    private fun payload(plan: StepPlan.Write): Map<String, Any?> =
        when (val change = plan.change) {
            is HistoryChange.Add -> {
                val (name, release, reRelease) = change.item.fields
                val createdAt = change.item.createdAt ?: Sentinel.ServerTimestamp // it was this phone's estimate
                ItemPayloads.item(NewItem(name, change.item.have, plan.createdBy, createdAt, release, reRelease))
            }

            is HistoryChange.Remove -> {
                emptyMap()
            }

            is HistoryChange.Edit -> {
                ItemPayloads.edit(change.fields, change.after)
            }

            is HistoryChange.SetHave -> {
                ItemPayloads.have(change.have)
            }
        }
}

/** [doc]'s `createdAt` as the server set it; null while the copy holds only this phone's estimate. */
internal fun addedAt(doc: DocumentSnapshot): Instant? =
    doc.getTimestamp(CREATED_AT, NONE)?.let { Instant.ofEpochSecond(it.seconds, it.nanoseconds.toLong()) }
