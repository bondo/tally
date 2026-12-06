package dk.bjarkebjarke.tally.domain.list

/** "have of total" (OQ-9), shown as "12 of 30". */
data class Progress(
    val have: Int,
    val total: Int,
)
