package dk.bjarkebjarke.tally.data.household

import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import java.util.Date

/**
 * M2-60: the catalogue of the Firestore shapes older builds wrote (PLAN 3.1: a PR that changes a stored shape adds
 * the old one here and carries the label `test:upgrade`). Each shape lists every document it seeds, so a shape is
 * only what is written here, never what today's app would have written.
 */
internal data class OldShape(
    val id: String,
    val since: String,
    val docs: Map<String, Map<String, Any?>>,
) {
    /** Seeds every document of the shape past the rules (the Firestore emulator's admin access). */
    fun seed() = docs.forEach { (path, fields) -> EmulatorRest.seedFields(path, fields) }
}

private val EPOCH = Date(1_700_000_000_000L)

/** A household of before M2-15: no `inviteWindow`, `invitesInWindow` or `countedInvite`; [owner] is its only member. */
internal fun noCapKeys(
    hid: String,
    owner: String,
) = OldShape(
    id = "household-without-cap-keys",
    since = "before M2-15",
    docs =
        mapOf(
            "households/$hid" to
                mapOf(
                    "name" to "Home",
                    "createdBy" to owner,
                    "createdAt" to EPOCH,
                    "ownerUid" to owner,
                    "deleted" to false,
                ),
            "households/$hid/members/$owner" to
                mapOf("role" to "owner", "displayName" to "Ann", "joinedAt" to EPOCH),
            "users/$owner" to mapOf("householdId" to hid, "name" to "Ann"),
        ),
)

/** A household [former] made and handed to [owner] before M2-347: `createdBy` still names [former], who has left. */
internal fun handedOverKeepingCreator(
    hid: String,
    owner: String,
    former: String,
    member: String,
) = OldShape(
    id = "handed-over-household-keeping-created-by",
    since = "before M2-347",
    docs =
        mapOf(
            "households/$hid" to
                mapOf(
                    "name" to "Home",
                    "createdBy" to former,
                    "createdAt" to EPOCH,
                    "ownerUid" to owner,
                    "deleted" to false,
                ),
            "households/$hid/members/$owner" to
                mapOf("role" to "owner", "displayName" to "Ann", "joinedAt" to EPOCH, "viaInvite" to "${hid}_code"),
            "households/$hid/members/$member" to
                mapOf("role" to "member", "displayName" to "Bob", "joinedAt" to EPOCH, "viaInvite" to "${hid}_code"),
            "users/$owner" to mapOf("householdId" to hid, "name" to "Ann"),
            "users/$member" to mapOf("householdId" to hid, "name" to "Bob"),
        ),
)

/** A tombstone of before M2-16: it keeps `createdBy`; [member] still has a member doc and the stale `householdId`. */
internal fun tombstoneKeepingCreator(
    hid: String,
    owner: String,
    member: String,
) = OldShape(
    id = "tombstone-keeping-created-by",
    since = "before M2-16",
    docs =
        mapOf(
            "households/$hid" to
                mapOf(
                    "name" to "",
                    "createdBy" to owner,
                    "createdAt" to EPOCH,
                    "ownerUid" to owner,
                    "deleted" to true,
                ),
            "households/$hid/members/$member" to
                mapOf("role" to "member", "displayName" to "Bob", "joinedAt" to EPOCH),
            "users/$member" to mapOf("householdId" to hid, "name" to "Bob"),
        ),
)

/** A users doc of before M1-39: a household and no `name`. */
internal fun userWithoutName(
    hid: String,
    uid: String,
) = OldShape(
    id = "users-doc-without-name",
    since = "before M1-39",
    docs =
        mapOf(
            "households/$hid" to
                mapOf(
                    "name" to "Home",
                    "createdBy" to uid,
                    "createdAt" to EPOCH,
                    "ownerUid" to uid,
                    "deleted" to false,
                ),
            "households/$hid/members/$uid" to
                mapOf("role" to "owner", "displayName" to "Ann", "joinedAt" to EPOCH),
            "users/$uid" to mapOf("householdId" to hid),
        ),
)

/** A users doc of before M2-197: no `pinned`, in no household. */
internal fun userWithoutPinned(uid: String) =
    OldShape(
        id = "users-doc-without-pinned",
        since = "before M2-197",
        docs = mapOf("users/$uid" to mapOf("householdId" to null, "name" to "Ann")),
    )

/** A users doc of before M2-199: pins and no `archived`, in no household. */
internal fun userWithoutArchived(
    uid: String,
    pinned: String,
) = OldShape(
    id = "users-doc-without-archived",
    since = "before M2-199",
    docs = mapOf("users/$uid" to mapOf("householdId" to null, "name" to "Ann", "pinned" to listOf(pinned))),
)

/** A private list of before M2-270: no `sort` and no order document, with [items], an item each. */
internal fun listWithoutSort(
    listId: String,
    uid: String,
    vararg items: String,
) = OldShape(
    id = "list-without-sort",
    since = "before M2-270",
    docs =
        mapOf(
            "lists/$listId" to
                mapOf(
                    "kind" to "PLAIN",
                    "name" to "Food",
                    "createdBy" to uid,
                    "sharedWith" to null,
                    "schemaVersion" to 1,
                    "createdAt" to EPOCH,
                    "updatedAt" to EPOCH,
                    "itemCount" to items.size,
                    "haveCount" to 0,
                ),
        ) +
            items.associate { id ->
                "lists/$listId/items/$id" to
                    mapOf(
                        "name" to "Milk",
                        "have" to false,
                        "createdBy" to uid,
                        "createdAt" to EPOCH,
                        "updatedBy" to uid,
                        "updatedAt" to EPOCH,
                    )
            },
)

/** A private list of before M3-15.1: today's order chosen and an item counted since M2-270, and no `historyFrom`. */
internal fun listWithoutHistory(
    listId: String,
    uid: String,
    item: String,
): OldShape {
    val older = listWithoutSort(listId, uid, item).docs
    val list = older.getValue("lists/$listId") + mapOf("sort" to "KIND", "countedItem" to item)
    return OldShape(
        id = "list-without-history",
        since = "before M3-15.1",
        docs = older + mapOf("lists/$listId" to list),
    )
}

/**
 * A removed member as every build since the first Play internal build writes it: a marker, no member doc and a stale
 * `householdId`.
 */
internal fun removedMarker(
    hid: String,
    owner: String,
    removed: String,
) = OldShape(
    id = "removed-marker-with-stale-household-id",
    since = "first Play internal build",
    docs =
        noCapKeys(hid, owner).docs +
            mapOf(
                "households/$hid/removed/$removed" to mapOf("removedAt" to EPOCH),
                "users/$removed" to mapOf("householdId" to hid, "name" to "Bob"),
            ),
)

/** A household doc whose `deleted` is a string: not in the catalogue as a shape any build wrote; a defined error. */
internal fun wrongTypeDeleted(
    hid: String,
    owner: String,
) = OldShape(
    id = "wrong-type-deleted",
    since = "never written by a build (negative case)",
    docs =
        noCapKeys(hid, owner).docs +
            mapOf(
                "households/$hid" to
                    mapOf("name" to "Home", "createdBy" to owner, "ownerUid" to owner, "deleted" to "no"),
            ),
)

/** A users doc whose `householdId` and `name` are numbers: not a shape any build wrote; a defined error. */
internal fun wrongTypeUser(
    hid: String,
    uid: String,
) = OldShape(
    id = "wrong-type-users-doc",
    since = "never written by a build (negative case)",
    docs = noCapKeys(hid, uid).docs + mapOf("users/$uid" to mapOf("householdId" to 7L, "name" to 5L)),
)

/** A live household doc the rules let a member read, whose `name` is a number: no build wrote it; a defined error. */
internal fun wrongTypeName(
    hid: String,
    owner: String,
) = OldShape(
    id = "wrong-type-household-name",
    since = "never written by a build (negative case)",
    docs =
        noCapKeys(hid, owner).docs +
            mapOf(
                "households/$hid" to
                    mapOf("name" to 5L, "createdBy" to owner, "ownerUid" to owner, "deleted" to false),
            ),
)
