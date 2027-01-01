package dk.bjarkebjarke.tally.data.shape

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.list.ConflictHalf
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.NamedStep
import java.time.Instant

/** A field value that is not data: the server's time, a counter step, a field removal. */
internal sealed interface Sentinel {
    data object ServerTimestamp : Sentinel

    data class Increment(
        val by: Long,
    ) : Sentinel

    data object Delete : Sentinel

    /** One entry added to an array, unless it is in it. */
    data class ArrayUnion(
        val entry: String,
    ) : Sentinel

    /** Every occurrence of one entry taken out of an array. */
    data class ArrayRemove(
        val entry: String,
    ) : Sentinel
}

private val now = Sentinel.ServerTimestamp

/**
 * Every payload the app writes, as pure builders (M2-76): no Firebase type in a result, so a JVM test can compare the
 * shapes with a fixture (M2-76.3, M2-76.4). [toFirestore] turns a result into what the SDK takes. This object holds the
 * users doc and the member doc's name copy; [HouseholdPayloads] the households';
 * [ListPayloads], [OrderPayloads], [ItemPayloads] and [HistoryPayloads] the lists', their orders', items' and logs'.
 */
internal object UserPayloads {
    fun userName(name: String) = mapOf("name" to name)

    fun newUser(name: String) = mapOf("householdId" to null, "name" to name)

    fun userHousehold(householdId: String?) = mapOf("householdId" to householdId)

    fun memberName(name: String) = mapOf("displayName" to name)

    fun pin(listId: String) = mapOf("pinned" to Sentinel.ArrayUnion(listId))

    fun unpin(listId: String) = mapOf("pinned" to Sentinel.ArrayRemove(listId))

    /** Also takes the pin off, in the same write (M2.md N13). */
    fun archive(listId: String) =
        mapOf("archived" to Sentinel.ArrayUnion(listId), "pinned" to Sentinel.ArrayRemove(listId))

    /** Also takes off a pin that a second phone left (LIST-06.4). */
    fun unarchive(listId: String) =
        mapOf("archived" to Sentinel.ArrayRemove(listId), "pinned" to Sentinel.ArrayRemove(listId))
}

/** Households, members, invites and the removed marker. */
internal object HouseholdPayloads {
    fun household(
        uid: String,
        name: String,
    ) = mapOf("createdBy" to uid, "createdAt" to now, "ownerUid" to uid, "deleted" to false, "name" to name)

    fun ownerMember(displayName: String) = mapOf("role" to "owner", "displayName" to displayName, "joinedAt" to now)

    fun joinMember(
        displayName: String,
        code: String,
    ) = mapOf("role" to "member", "displayName" to displayName, "joinedAt" to now, "viaInvite" to code)

    fun invite(
        householdId: String,
        uid: String,
        expiresAt: Instant,
        householdName: String?,
    ) = mapOf(
        "householdId" to householdId,
        "createdBy" to uid,
        "expiresAt" to expiresAt,
        "createdAt" to now,
        "householdName" to householdName,
    )

    /** The household update that counts an invite: a new window, or +1 in the current one (M2-15). */
    fun inviteCount(
        code: String,
        opensWindow: Boolean,
    ): Map<String, Any?> {
        val count =
            if (opensWindow) {
                mapOf("inviteWindow" to now, "invitesInWindow" to 1)
            } else {
                mapOf("invitesInWindow" to Sentinel.Increment(1))
            }
        return count + ("countedInvite" to Invites.countedInvite(code))
    }

    fun removedMarker() = mapOf("removedAt" to now)

    /** The household update of a hand-over to [uid]: it also empties `createdBy` (M2-346). */
    fun handOver(uid: String) = mapOf("ownerUid" to uid, "createdBy" to null)

    fun role(role: String) = mapOf("role" to role)

    fun tombstone() = mapOf("deleted" to true, "name" to "", "createdBy" to null)
}

/** Lists: create, rename, share, the deleting flag, and the nulling of a former member's uid. */
internal object ListPayloads {
    fun list(
        kind: String,
        name: String,
        uid: String,
        schemaVersion: Int,
    ) = mapOf(
        "kind" to kind,
        "name" to ListValidation.normalizedListName(name),
        "createdBy" to uid,
        "sharedWith" to null,
        "schemaVersion" to schemaVersion,
        "createdAt" to now,
        "updatedAt" to now,
        "itemCount" to 0,
        "haveCount" to 0,
    )

    fun listName(name: String) = mapOf("name" to ListValidation.normalizedListName(name), "updatedAt" to now)

    /** Share ([householdId]) or stop sharing (null): `sharedWith` and `updatedAt`. */
    fun sharedWith(householdId: String?) = mapOf("sharedWith" to householdId, "updatedAt" to now)

    /**
     * The share of a list with a history (M3.md H10, H13): nobody but its creator reads a change from before it. The
     * rules want both keys there, and refuse them on a list without a history.
     */
    fun sharedFromNow(householdId: String) =
        sharedWith(householdId) + mapOf("historyFrom" to now, "historyPrivate" to true)

    /** The start of a list's history, once, before its first log (M3.md H7, H13); the rules refuse a second one. */
    fun historyStarted() = mapOf("historyFrom" to now, "updatedAt" to now)

    fun deleting() = mapOf("deleting" to true, "updatedAt" to now)

    /** The history of a list being deleted is gone (M3.md H11): the rules let a list with one go only after this. */
    fun historyCleared() = mapOf("historyCleared" to true, "updatedAt" to now)

    /** The order everyone sees (M2.md K7): HAND (My order; the first time with [OrderPayloads.start]) or KIND. */
    fun sort(sort: String) = mapOf("sort" to sort, "updatedAt" to now)
}

/** My order of a list, the document `order/hand` (M2.md 9.2). */
internal object OrderPayloads {
    /** The start, once, in one batch with [ListPayloads.sort] (K8): [ids] of every item, in today's order. */
    fun start(ids: List<String>) =
        mapOf("start" to ids.joinToString(""), "startedAt" to now, "placed" to emptyMap<String, Any?>())

    /**
     * A move (K10), for an `update()`: the [places] it sets and the entries it takes out, each by its own path, so the
     * places another phone set stay. No id is in both, as in a `HandMove`.
     */
    fun move(
        places: Map<String, String>,
        takeOut: Set<String> = emptySet(),
    ): Map<String, Any?> =
        places.mapKeys { (id, _) -> placeOf(id) } + takeOut.associate { placeOf(it) to Sentinel.Delete }

    /** The path of [id]'s place, as `update()` reads a key with a dot; an item id has none (the rules check it). */
    private fun placeOf(id: String) = "placed.$id"
}

/** A new item as an add or an Undo creates it; [createdAt] is the server's time or the deleted item's own. */
internal data class NewItem(
    val name: String,
    val have: Boolean,
    val createdBy: String?,
    val createdAt: Any,
    val releaseYear: Int?,
    val reReleaseYear: Int?,
)

/** Items and the list counters their writes carry. */
internal object ItemPayloads {
    fun stamp(uid: String) = mapOf("updatedAt" to now, "updatedBy" to uid)

    /** Only the years that are set (OQ-19). */
    fun item(new: NewItem) =
        mapOf("name" to new.name, "have" to new.have, "createdBy" to new.createdBy, "createdAt" to new.createdAt) +
            listOfNotNull(
                new.releaseYear?.let { "releaseYear" to it },
                new.reReleaseYear?.let { "reReleaseYear" to it },
            )

    /** An anonymise page's update of one item: the flagged uid fields, set to null. */
    fun anonymised(
        createdBy: Boolean,
        updatedBy: Boolean,
    ): Map<String, Any?> =
        listOfNotNull("createdBy".takeIf { createdBy }, "updatedBy".takeIf { updatedBy }).associateWith { null }

    fun have(have: Boolean) = mapOf("have" to have)

    /** An edit's changed [fields] only; a cleared year is removed. */
    fun edit(
        changed: Collection<ItemField>,
        fields: ItemFields,
    ): Map<String, Any?> =
        changed.associate { field ->
            field.key to
                when (field) {
                    ItemField.Name -> ListValidation.normalizedItemName(fields.name)
                    ItemField.ReleaseYear -> fields.releaseYear ?: Sentinel.Delete
                    ItemField.ReReleaseYear -> fields.reReleaseYear ?: Sentinel.Delete
                }
        }

    /** The list update of a counted batch: the deltas that are not 0, `countedItem` and `updatedAt`. */
    fun counts(
        batch: ItemBatch,
        counted: String,
    ): Map<String, Any?> =
        listOf("itemCount" to batch.itemCountDelta, "haveCount" to batch.haveCountDelta)
            .filter { it.second != 0 }
            .associate { (key, delta) -> key to Sentinel.Increment(delta.toLong()) } +
            mapOf("countedItem" to counted, "updatedAt" to now)
}

/**
 * My log of a list, `history/{log}` with its `changes` (M3.md H7): the account id is only in the log's document, never
 * in an entry (H8). The document's id is random, as the SDK makes one.
 */
internal object HistoryPayloads {
    fun log(uid: String) = mapOf("uid" to uid, "since" to now)

    /** The close of a log, once (M3.md H9): nobody writes into it any more, and nothing says whose it was. */
    fun closed() = mapOf("uid" to null, "until" to now)

    /**
     * The entry of [change], in one batch with it, its values as the item stores them. [name]: the item's on the screen
     * at the tap, which only a tick and an edit that leaves the name alone take along, as no other value of theirs says
     * it (H18). [base] is [dk.bjarkebjarke.tally.domain.list.HistoryEntry.base]; [step]: of an Undo or Redo.
     */
    fun entry(
        itemId: String,
        change: HistoryChange,
        name: String,
        base: Instant?,
        step: NamedStep? = null,
    ): Map<String, Any?> {
        val (before, after) = beforeAndAfter(change)
        val named = before == null || after == null || ItemField.Name.key in after
        return mapOf("item" to itemId, "before" to before, "after" to after, "at" to now, "base" to base) +
            listOfNotNull(
                ("name" to name).takeUnless { named },
                ("mine" to true).takeIf { (change as? HistoryChange.Remove)?.mine == true },
            ) + step?.keys().orEmpty()
    }

    /** All of an item that comes or goes, else only what changed; a year that is not there has no key. */
    private fun beforeAndAfter(change: HistoryChange): Pair<Map<String, Any?>?, Map<String, Any?>?> =
        when (change) {
            is HistoryChange.Add -> null to whole(change.item)
            is HistoryChange.Remove -> whole(change.item) to null
            is HistoryChange.Edit -> changed(change, change.before) to changed(change, change.after)
            is HistoryChange.SetHave -> ItemPayloads.have(!change.have) to ItemPayloads.have(change.have)
            is HistoryChange.Move -> error("no entry of a move is stored before M3-25.2")
        }

    /** With the server's time where the phone does not know the item's `createdAt` (OQ-37). */
    private fun whole(item: ItemValues): Map<String, Any?> {
        val createdAt = item.createdAt ?: now
        val new = item.fields.run { NewItem(name, item.have, null, createdAt, releaseYear, reReleaseYear) }
        return ItemPayloads.item(new) - "createdBy"
    }

    private fun changed(
        edit: HistoryChange.Edit,
        values: ItemFields,
    ) = ItemPayloads.edit(edit.fields, values).filterValues { it != Sentinel.Delete }

    private fun NamedStep.keys(): Map<String, String> {
        val part =
            when {
                late -> "late"
                half == ConflictHalf.Other -> "other"
                half == ConflictHalf.Before -> "before"
                else -> null
            }
        return mapOf((if (redo) "redoes" else "undoes") to before) + listOfNotNull(part?.let { "step" to it })
    }
}

/** The item doc's key of this field, which an edit's update() writes. */
internal val ItemField.key: String
    get() =
        when (this) {
            ItemField.Name -> "name"
            ItemField.ReleaseYear -> "releaseYear"
            ItemField.ReReleaseYear -> "reReleaseYear"
        }

/** A payload as the Firestore SDK takes it. */
internal fun Map<String, Any?>.toFirestore(): Map<String, Any?> = mapValues { (_, value) -> sent(value) }

private fun sent(value: Any?): Any? =
    when (value) {
        Sentinel.ServerTimestamp -> FieldValue.serverTimestamp()
        is Sentinel.Increment -> FieldValue.increment(value.by)
        Sentinel.Delete -> FieldValue.delete()
        is Sentinel.ArrayUnion -> FieldValue.arrayUnion(value.entry)
        is Sentinel.ArrayRemove -> FieldValue.arrayRemove(value.entry)
        is Instant -> Timestamp(value.epochSecond, value.nano)
        is Map<*, *> -> value.mapValues { (_, inner) -> sent(inner) }
        else -> value
    }
