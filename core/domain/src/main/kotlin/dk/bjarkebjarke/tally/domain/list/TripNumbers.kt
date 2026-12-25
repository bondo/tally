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

/**
 * How many of each thing a trip needs (PLAN 4, TRIP-01): [PackingLine.amount], times the nights divided by
 * [PackingLine.perNights] and rounded up, times the people if [PackingLine.perPerson], at most [MAX_NUMBER].
 */
object TripNumbers {
    /** The amounts of a [PackingLine]; a trip's own line goes up to [MAX_NUMBER]. */
    val AMOUNTS = 1..999
    val PER_NIGHTS = 1..365
    val NIGHTS = 1..365
    val PEOPLE = 1..50
    const val MAX_NUMBER = 9_999

    /**
     * One line for each of [lines], in the same order; nothing is merged. Anything outside the ranges above is an
     * [IllegalArgumentException]: the caller validates input.
     */
    fun of(
        lines: List<PackingLine>,
        nights: Int,
        people: Int,
    ): List<TripLine> {
        require(nights in NIGHTS) { "nights $nights" }
        require(people in PEOPLE) { "people $people" }
        return lines.map { TripLine(it.name, number(it, nights, people)) }
    }

    // Exact in Long: the checked ranges keep every product far below its limit.
    private fun number(
        line: PackingLine,
        nights: Int,
        people: Int,
    ): Int {
        require(line.amount in AMOUNTS) { "amount ${line.amount}" }
        val perNights = line.perNights
        require(perNights == null || perNights in PER_NIGHTS) { "perNights $perNights" }
        val periods = if (perNights == null) 1 else (nights + perNights - 1) / perNights
        val persons = if (line.perPerson) people else 1
        return minOf(line.amount.toLong() * periods * persons, MAX_NUMBER.toLong()).toInt()
    }
}
