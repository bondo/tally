package dk.bjarkebjarke.tally.home

/** The partial-read notice (LIST-01.9): TalkBack reads it again when [told] changes; [retrying], its button is off. */
data class PartialNotice(
    val told: Int,
    val retrying: Boolean = false,
)
