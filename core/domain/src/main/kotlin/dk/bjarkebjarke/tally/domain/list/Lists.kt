package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** The two list types (M2.md L3): items have a name only, or also an optional release and re-release year. */
enum class ListKind { PLAIN, COLLECTION }

/**
 * A list as `lists/{lid}` stores it (M2.md L3). [sharedWith] is a household id or null (private); the counts are the
 * stored counters of L2. [deleting] is L4's flag (false when absent): the overview hides such a list and a reader
 * finishes its delete. [schemaVersion] is the stored version read for the M2-80 gate (null when missing). [sort] is the
 * order everyone sees (ITEM-08), KIND when missing or unknown. `countedItem` is a write-path field the model leaves
 * out on purpose (L2); `updatedBy` is not kept (L3). [historyFrom]: from when on the others read its history, if any.
 */
data class TallyList(
    val id: String,
    val kind: ListKind,
    val name: String,
    val createdBy: String?,
    val sharedWith: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val itemCount: Int,
    val haveCount: Int,
    val deleting: Boolean = false,
    val schemaVersion: Long? = null,
    val sort: ItemOrder = ItemOrder.KIND,
    val historyFrom: Instant? = null,
) {
    /** False when the stored [schemaVersion] is newer than this app knows (M2-80). */
    val editable: Boolean get() = ListSchema.editable(schemaVersion)

    /** The household [uid] reads this list as a member of (LIST-01); null for its creator, who needs none. */
    fun readThrough(uid: String): String? = sharedWith.takeUnless { createdBy == uid }
}

/**
 * An item as `lists/{lid}/items/{iid}` stores it. The years are set only on a [ListKind.COLLECTION] list, each
 * optional and independent of the other (OQ-19). A null uid is an anonymised one (OQ-18).
 */
data class ListItem(
    val id: String,
    val name: String,
    val have: Boolean,
    val releaseYear: Int?,
    val reReleaseYear: Int?,
    val createdBy: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val updatedBy: String?,
)
