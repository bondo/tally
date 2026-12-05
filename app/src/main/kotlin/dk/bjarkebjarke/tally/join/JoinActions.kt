package dk.bjarkebjarke.tally.join

class JoinActions(
    val onConfirm: () -> Unit,
    val onRetry: () -> Unit,
    /** Not now, or the message's Close: the link is dropped and the home shows. */
    val onClose: () -> Unit,
)

/**
 * The join screen closed (Not now, Close, system Back or a finished join): the view model reads the next invite again,
 * even of the same code, and the opened link is dropped. The view model outlives the screen, so both are needed.
 */
fun closeInvite(
    join: JoinViewModel,
    pending: PendingInvite,
) {
    join.close()
    pending.clear()
}
