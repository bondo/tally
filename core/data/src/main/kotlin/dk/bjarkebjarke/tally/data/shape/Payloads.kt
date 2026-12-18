package dk.bjarkebjarke.tally.data.shape

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.domain.household.Invites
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
 * Every payload the app writes, as pure builders (M2-76): no Firebase type in a result, so a JVM test can describe the
 * shapes ([WriteShapes]) and compare them with the newest fixture under firebase/test/compat. [toFirestore] turns a
 * result into what the SDK takes. A payload built inline at a call site is not allowed (the shape test scans for it).
 * The users doc and the member doc's name copy:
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
