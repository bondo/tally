package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** A shared list as the phone had it when its user deleted it, or as the server holds it then (M2-330.1). */
data class SeenList(
    val updatedAt: Instant?,
    val itemCount: Int,
    val haveCount: Int,
) {
    /**
     * Whether the server's list, [now], is this one still. A null [updatedAt]: a change of this phone was queued. The
     * counts tell what others did before a change of this phone, as its answer moves [updatedAt] past that unread;
     * counts that are the same again, as after an add and a removal, tell nothing then.
     */
    fun isStill(now: SeenList): Boolean =
        (updatedAt == null || updatedAt == now.updatedAt) && itemCount == now.itemCount && haveCount == now.haveCount
}
