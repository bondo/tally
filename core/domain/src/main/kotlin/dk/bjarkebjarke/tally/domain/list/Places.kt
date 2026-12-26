package dk.bjarkebjarke.tally.domain.list

import java.math.BigInteger
import java.time.Instant

/**
 * The arithmetic of places (M2.md K1 to K3): a place is a fraction between 0 and 1 written in base 62, without trailing
 * zeros, so places sort as their texts do. All of it is on whole numbers.
 */
internal object Places {
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val MAX_LENGTH = 50
    private const val STEP_LENGTH = 7
    private const val START_LENGTH = 3
    private const val TIME_LENGTH = 9
    private const val MICROS = 1_000_000L
    private const val NANOS_PER_MICRO = 1_000
    private val BASE = BigInteger.valueOf(DIGITS.length.toLong())
    private val VALID = Regex("[0-9A-Za-z]{0,${MAX_LENGTH - 1}}[1-9A-Za-z]")

    private val END = BASE.pow(MAX_LENGTH)

    fun valid(place: String): Boolean = VALID.matches(place)

    /** [place] as a number of all its 50 digits, to compare the room between places without making any. */
    fun whole(place: String): BigInteger = number(place, MAX_LENGTH)

    /** Whether [between] has room for [count] places between two [whole] places; null is an open end. */
    fun fits(
        low: BigInteger?,
        high: BigInteger?,
        count: Int,
    ): Boolean = count == 0 || (high ?: END) - (low ?: BigInteger.ZERO) > count.toBigInteger()

    /** The place of the item at [index] in `start` (K2). */
    fun ofStart(index: Int): String = "G" + padded(BigInteger.valueOf(index.toLong()), START_LENGTH) + "V"

    /** The place of an item that is not in `start`, from its `createdAt` in microseconds (K2). */
    fun ofCreation(createdAt: Instant): String {
        val micros = createdAt.epochSecond * MICROS + createdAt.nano / NANOS_PER_MICRO
        val max = BASE.pow(TIME_LENGTH) - BigInteger.ONE
        return "W" + padded(BigInteger.valueOf(micros).max(BigInteger.ZERO).min(max), TIME_LENGTH) + "V"
    }

    /**
     * [count] places in order, strictly between [low] and [high]; null when there is no room. With one end open they
     * step from the other in the 7th digit (K3); otherwise they are spread evenly over the shortest
     * texts that fit (K4).
     */
    fun between(
        low: String?,
        high: String?,
        count: Int,
    ): List<String>? =
        when {
            count == 0 -> {
                emptyList()
            }

            low != null && high == null -> {
                stepped(number(low, STEP_LENGTH) + BigInteger.ONE, count)
                    ?: spread(low, null, count)
            }

            low == null && high != null -> {
                stepped(number(high, STEP_LENGTH) - count.toBigInteger(), count)
                    ?: spread(null, high, count)
            }

            else -> {
                spread(low, high, count)
            }
        }

    private fun stepped(
        first: BigInteger,
        count: Int,
    ): List<String>? {
        val end = first + count.toBigInteger()
        if (first < BigInteger.ONE || end > BASE.pow(STEP_LENGTH)) return null
        return List(count) { text(first + it.toBigInteger(), STEP_LENGTH) }
    }

    private fun spread(
        low: String?,
        high: String?,
        count: Int,
    ): List<String>? {
        val from = low?.let(::whole) ?: BigInteger.ZERO
        val to = high?.let(::whole) ?: END
        val parts = (count + 1).toBigInteger()
        for (length in 1..MAX_LENGTH) {
            val unit = BASE.pow(MAX_LENGTH - length)
            val first = from / unit + BigInteger.ONE
            val room = (to - BigInteger.ONE) / unit - first + BigInteger.ONE
            if (room >= count.toBigInteger()) {
                return List(count) {
                    val offset = (it + 1).toBigInteger() * (room + BigInteger.ONE) / parts - BigInteger.ONE
                    text(first + offset, length)
                }
            }
        }
        return null
    }

    /** The first [length] digits of [place] as a number. */
    private fun number(
        place: String,
        length: Int,
    ): BigInteger =
        place.padEnd(length, '0').take(length).fold(BigInteger.ZERO) { sum, digit ->
            sum * BASE + DIGITS.indexOf(digit).toBigInteger()
        }

    /** [number] as a place: [padded] without trailing zeros. */
    private fun text(
        number: BigInteger,
        length: Int,
    ): String = padded(number, length).trimEnd('0')

    private fun padded(
        number: BigInteger,
        length: Int,
    ): String {
        var rest = number
        val digits = CharArray(length)
        for (i in length - 1 downTo 0) {
            val (quotient, remainder) = rest.divideAndRemainder(BASE)
            digits[i] = DIGITS[remainder.toInt()]
            rest = quotient
        }
        return String(digits)
    }
}
