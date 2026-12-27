package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/**
 * A shared list as this phone had it when its user deleted it, or as the server holds it as the delete is sent
 * (M2-330.1, LIST-04.3). [updatedAt] is null while a change of this phone was still queued.
 */
data class SeenList(
    val updatedAt: Instant?,
    val itemCount: Int,
    val haveCount: Int,
) {
    /**
     * Whether the server's list, [now], is still this one, so that the delete takes nothing the user has not seen. The
     * counts tell of what others did before a change of this phone, whose answer moves [updatedAt] past it unread.
     * Counts that are the same again, as after an add and a removal of others, tell nothing then.
     */
    fun isStill(now: SeenList): Boolean = updatedAt == now.updatedAt
}
