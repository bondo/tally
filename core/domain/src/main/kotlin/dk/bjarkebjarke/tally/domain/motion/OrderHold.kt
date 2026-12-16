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

/** The state of an order hold: the order shown, the latest order that arrived, and whether a motion runs. */
data class OrderHold<K>(
    val shown: List<K> = emptyList(),
    val latest: List<K> = emptyList(),
    val moving: Boolean = false,
) {
    fun next(event: OrderHoldEvent<K>): OrderHold<K> =
        if (event is OrderHoldEvent.Arrived) copy(latest = event.order) else this
}
