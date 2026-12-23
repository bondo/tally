package dk.bjarkebjarke.tally.household

/**
 * The visits to a screen whose view model outlives them (ADR 0005): [reopened] runs at an [opened] that follows a
 * [closed]. A configuration change is neither, so the route does not call [closed] for it.
 */
class ScreenVisits(
    private val reopened: () -> Unit,
) {
    /** How often the screen was left: an answer to a call made before the last time belongs to an old visit. */
    var closes = 0
        private set
    private var shut = false

    fun opened() {
        if (!shut) return
        shut = false
        reopened()
    }

    fun closed() {
        shut = true
        closes++
    }
}
