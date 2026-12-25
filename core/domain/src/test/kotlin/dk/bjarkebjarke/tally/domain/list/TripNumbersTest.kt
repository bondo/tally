package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.math.BigInteger

// trace: M4-05.1 TRIP-01.2 TRIP-01.3

// Few names, so that the same thing is often on two lines.
private val names = Arb.element("Tent", "T-shirt", "Håndklæde", "🧴")
private val anyName =
    Arb.string(0..8, Arb.int(0x20..0x1F64F).filter { it !in 0xD800..0xDFFF }.map { Codepoint(it) })

private fun packingLines(name: Arb<String>) =
    Arb.list(
        Arb.bind(
            name,
            Arb.int(TripNumbers.AMOUNTS),
            Arb.int(TripNumbers.PER_NIGHTS).orNull(nullProbability = 0.3),
            Arb.boolean(),
        ) { n, amount, perNights, perPerson -> PackingLine(n, amount, perNights, perPerson) },
        0..20,
    )

private val lines = packingLines(names)

private val nightCounts = Arb.int(TripNumbers.NIGHTS)
private val peopleCounts = Arb.int(TripNumbers.PEOPLE)

/** The slow reference for [TripNumbers]: unbounded whole numbers. */
private fun reference(
    line: PackingLine,
    nights: Int,
    people: Int,
): Int {
    var number = line.amount.toBigInteger()
    line.perNights?.let {
        val (whole, rest) = nights.toBigInteger().divideAndRemainder(it.toBigInteger())
        number *= if (rest.signum() == 0) whole else whole + BigInteger.ONE
    }
    if (line.perPerson) number *= people.toBigInteger()
    return number.min(9_999.toBigInteger()).toInt()
}

private fun numberOf(
    line: PackingLine,
    nights: Int,
    people: Int,
): Int = TripNumbers.of(listOf(line), nights, people).single().number

class TripNumbersTest :
    FunSpec({
        test("the limits are those of PLAN 4") {
            TripNumbers.AMOUNTS shouldBe 1..999
            TripNumbers.PER_NIGHTS shouldBe 1..365
            TripNumbers.NIGHTS shouldBe 1..365
            TripNumbers.PEOPLE shouldBe 1..50
            TripNumbers.MAX_NUMBER shouldBe 9_999
        }

        test("20 T-shirts and 1 tent for 5 nights and 4 people") {
            val list =
                listOf(
                    PackingLine("T-shirt", 1, perNights = 1, perPerson = true),
                    PackingLine("Tent", 1),
                )
            TripNumbers.of(list, nights = 5, people = 4) shouldContainExactly
                listOf(TripLine("T-shirt", 20), TripLine("Tent", 1))
        }

        test("a started period counts as a whole one") {
            val shampoo = PackingLine("Shampoo", 1, perNights = 7)
            numberOf(shampoo, nights = 5, people = 4) shouldBe 1
            numberOf(shampoo, nights = 7, people = 4) shouldBe 1
            numberOf(shampoo, nights = 8, people = 4) shouldBe 2
        }

        test("1 and 365 nights") {
            val perNight = PackingLine("Socks", 2, perNights = 1)
            numberOf(perNight, nights = 1, people = 1) shouldBe 2
            numberOf(perNight, nights = 365, people = 1) shouldBe 730
            numberOf(PackingLine("Soap", 3, perNights = 365), nights = 365, people = 1) shouldBe 3
        }

        test("1 and 50 people") {
            val perPerson = PackingLine("Toothbrush", 2, perPerson = true)
            numberOf(perPerson, nights = 3, people = 1) shouldBe 2
            numberOf(perPerson, nights = 3, people = 50) shouldBe 100
        }

        test("no number is above 9999") {
            fun perPerson(amount: Int) = PackingLine("Peg", amount, perPerson = true)
            numberOf(perPerson(303), nights = 1, people = 33) shouldBe 9_999
            numberOf(perPerson(200), nights = 1, people = 50) shouldBe 9_999
            numberOf(PackingLine("Peg", 999, perNights = 1, perPerson = true), nights = 365, people = 50) shouldBe 9_999
            numberOf(PackingLine("Peg", 769, perNights = 1), nights = 13, people = 1) shouldBe 9_997
            numberOf(PackingLine("Peg", 999, perNights = 1), nights = 11, people = 1) shouldBe 9_999
        }

        test("a packing list with no line gives a trip with no line") {
            TripNumbers.of(emptyList(), nights = 1, people = 1).shouldBeEmpty()
        }

        test("the same thing on two lines is on two lines of the trip") {
            val list = listOf(PackingLine("Towel", 1), PackingLine("Towel", 2, perPerson = true))
            TripNumbers.of(list, nights = 2, people = 3) shouldContainExactly
                listOf(TripLine("Towel", 1), TripLine("Towel", 6))
        }

        test("nights outside 1 to 365 are refused, also without a line") {
            for (nights in listOf(0, 366)) {
                shouldThrow<IllegalArgumentException> { TripNumbers.of(emptyList(), nights, people = 1) }
            }
        }

        test("people outside 1 to 50 are refused, also without a line") {
            for (people in listOf(0, 51)) {
                shouldThrow<IllegalArgumentException> { TripNumbers.of(emptyList(), nights = 1, people) }
            }
        }

        test("an amount of 0 or 1000 is refused") {
            for (amount in listOf(0, 1_000)) {
                shouldThrow<IllegalArgumentException> { numberOf(PackingLine("Cup", amount), nights = 1, people = 1) }
            }
        }

        test("per 0 or 366 nights is refused") {
            for (perNights in listOf(0, 366)) {
                shouldThrow<IllegalArgumentException> {
                    numberOf(PackingLine("Cup", 1, perNights = perNights), nights = 1, people = 1)
                }
            }
        }

        test("a trip has as many lines as its packing list, with the same names in the same order") {
            checkAll(packingLines(anyName), nightCounts, peopleCounts) { list, nights, people ->
                TripNumbers.of(list, nights, people).map { it.name } shouldBe list.map { it.name }
            }
        }

        test("every number is 1 to 9999 and equals the BigInteger reference") {
            checkAll(lines, nightCounts, peopleCounts) { list, nights, people ->
                val numbers = TripNumbers.of(list, nights, people).map { it.number }
                numbers shouldBe list.map { reference(it, nights, people) }
                numbers.forEach { it shouldBeInRange 1..9_999 }
            }
        }

        test("more nights never give less") {
            checkAll(lines, nightCounts, nightCounts, peopleCounts) { list, n1, n2, people ->
                val fewer = TripNumbers.of(list, minOf(n1, n2), people)
                val more = TripNumbers.of(list, maxOf(n1, n2), people)
                fewer.zip(more).forEach { (less, most) -> most.number shouldBeGreaterThanOrEqual less.number }
            }
        }

        test("more people never give less") {
            checkAll(lines, nightCounts, peopleCounts, peopleCounts) { list, nights, p1, p2 ->
                val fewer = TripNumbers.of(list, nights, minOf(p1, p2))
                val more = TripNumbers.of(list, nights, maxOf(p1, p2))
                fewer.zip(more).forEach { (less, most) -> most.number shouldBeGreaterThanOrEqual less.number }
            }
        }
    })
