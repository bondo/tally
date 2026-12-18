package dk.bjarkebjarke.tally.data.shape

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import java.time.Instant

/** A field value that is not data: the server's time, a counter step, a field removal. */
internal sealed interface Sentinel {
    data object ServerTimestamp : Sentinel

    data class Increment(
        val by: Long,
    ) : Sentinel

    data object Delete : Sentinel
}

private val now = Sentinel.ServerTimestamp

/**
 * Every payload the app writes, as pure builders (M2-76): no Firebase type in a result, so a JVM test can compare the
 * shapes with a fixture (M2-76.3, M2-76.4). [toFirestore] turns a result into what the SDK takes. This object holds the
 * users doc and the member doc's name copy; [HouseholdPayloads] the households'; lists and items follow (M2-76.2).
 */
internal object UserPayloads {
    fun userName(name: String) = mapOf("name" to name)

    fun newUser(name: String) = mapOf("householdId" to null, "name" to name)

    fun userHousehold(householdId: String?) = mapOf("householdId" to householdId)

    fun memberName(name: String) = mapOf("displayName" to name)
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

    fun ownerUid(uid: String) = mapOf("ownerUid" to uid)

    fun role(role: String) = mapOf("role" to role)

    fun tombstone() = mapOf("deleted" to true, "name" to "", "createdBy" to null)
}

/** Lists (stubs for the failing test, M2-76.2). */
internal object ListPayloads {
    fun list(
        kind: String,
        name: String,
        uid: String,
        schemaVersion: Int,
    ): Map<String, Any?> = mapOf("stub" to listOf(kind, name, uid, schemaVersion))

    fun listName(name: String): Map<String, Any?> = mapOf("stub" to name)

    fun sharedWith(householdId: String?): Map<String, Any?> = mapOf("stub" to householdId)

    fun deleting(): Map<String, Any?> = mapOf("stub" to now)

    fun nulled(keys: Collection<String>): Map<String, Any?> = mapOf("stub" to keys)
}

internal data class NewItem(
    val name: String,
    val have: Boolean,
    val createdBy: String?,
    val createdAt: Any,
    val releaseYear: Int?,
    val reReleaseYear: Int?,
)

internal object ItemPayloads {
    fun stamp(uid: String): Map<String, Any?> = mapOf("stub" to uid)

    fun item(new: NewItem): Map<String, Any?> = mapOf("stub" to new)

    fun have(have: Boolean): Map<String, Any?> = mapOf("stub" to have)

    fun edit(
        changed: Collection<ItemField>,
        fields: ItemFields,
    ): Map<String, Any?> = mapOf("stub" to listOf(changed, fields))

    fun counts(
        batch: ItemBatch,
        counted: String,
    ): Map<String, Any?> = mapOf("stub" to listOf(batch, counted))
}

internal val ItemField.key: String
    get() = name

/** A payload as the Firestore SDK takes it. */
internal fun Map<String, Any?>.toFirestore(): Map<String, Any?> =
    mapValues { (_, value) ->
        when (value) {
            Sentinel.ServerTimestamp -> FieldValue.serverTimestamp()
            is Sentinel.Increment -> FieldValue.increment(value.by)
            Sentinel.Delete -> FieldValue.delete()
            is Instant -> Timestamp(value.epochSecond, value.nano)
            else -> value
        }
    }
