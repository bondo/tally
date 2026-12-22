package dk.bjarkebjarke.tally.domain.motion

/** An event the order hold reacts to. */
sealed interface OrderHoldEvent<out K> {
    /** New data arrived: the rows in the order the data wants them. Keys are distinct. */
    data class Arrived<K>(
        val order: List<K>,
    ) : OrderHoldEvent<K>

    /** A motion (for example a screen transition) began. */
    data object MotionStarted : OrderHoldEvent<Nothing>

    /** The motion ended. */
    data object MotionSettled : OrderHoldEvent<Nothing>
}

/** The state of an order hold (M2-94.2): the order shown, the latest order that arrived, and whether a motion runs. */
data class OrderHold<K>(
    val shown: List<K> = emptyList(),
    val latest: List<K> = emptyList(),
    val moving: Boolean = false,
) {
    fun next(event: OrderHoldEvent<K>): OrderHold<K> =
        when (event) {
            is OrderHoldEvent.Arrived -> {
                copy(shown = if (moving) holdAgainst(event.order) else event.order, latest = event.order)
            }

            OrderHoldEvent.MotionStarted -> {
                copy(moving = true)
            }

            OrderHoldEvent.MotionSettled -> {
                OrderHold(shown = latest, latest = latest, moving = false)
            }
        }

    /** Keys already shown keep their place, removed keys leave, new keys follow in the order they arrived. */
    private fun holdAgainst(order: List<K>): List<K> {
        // sets: a list of thousands is held on the thread that draws, once per arrival (M2-129)
        val arrived = order.toHashSet()
        val kept = shown.filter { it in arrived }
        val keptKeys = kept.toHashSet()
        return kept + order.filter { it !in keptKeys }
    }
}
