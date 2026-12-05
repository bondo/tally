package dk.bjarkebjarke.tally.join

class JoinActions(
    val onConfirm: () -> Unit,
    val onRetry: () -> Unit,
    /** Not now, or the message's Close: the link is dropped and the home shows. */
    val onClose: () -> Unit,
)
