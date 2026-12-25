package dk.bjarkebjarke.tally.domain.list

/** One line of a packing list: [amount] of a thing, per [perNights] nights when set, per person when [perPerson]. */
data class PackingLine(
    val name: String,
    val amount: Int,
    val perNights: Int? = null,
    val perPerson: Boolean = false,
)

/** One line of a trip: how many [number] of a thing to pack. */
data class TripLine(
    val name: String,
    val number: Int,
)

/** How many of each thing a trip needs (PLAN 4, TRIP-01). */
object TripNumbers {
    val AMOUNTS = 1..999
    val PER_NIGHTS = 1..365
    val NIGHTS = 1..365
    val PEOPLE = 1..50
    const val MAX_NUMBER = 9_999

    /** One line for each of [lines], in the same order; nothing is merged. */
    fun of(
        lines: List<PackingLine>,
        nights: Int,
        people: Int,
    ): List<TripLine> = lines.map { TripLine(it.name, it.amount * nights * people) }
}
