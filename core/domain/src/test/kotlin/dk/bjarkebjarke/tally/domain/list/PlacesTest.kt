package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M2-270.4.1 ITEM-08.6

internal val PLACE = Regex("[0-9A-Za-z]{0,49}[1-9A-Za-z]")
private val LOWEST = "0".repeat(49) + "1"

class PlacesTest :
    FunSpec({
        test("a place is 1 to 50 base 62 digits, not ending in 0") {
            listOf("1", "0z", "z".repeat(50)).forEach { Places.valid(it) shouldBe true }
            listOf("", "0", "10", "a b", "æ", "1".repeat(51)).forEach { Places.valid(it) shouldBe false }
        }

        test("places of start and of createdAt keep their order, and every start place is before every other") {
            Places.ofStart(0) shouldBe "G000V"
            Places.ofStart(63) shouldBe "G011V"
            Places.ofCreation(Instant.ofEpochSecond(1, 5_000)) shouldBe "W000004C97V"
            Places.ofCreation(Instant.ofEpochSecond(-1)) shouldBe "W000000000V"
            Places.ofCreation(Instant.ofEpochSecond(100_000_000_000)) shouldBe "WzzzzzzzzzV"
        }

        test("one open end steps in the seventh digit, or spreads when the step leaves the range") {
            Places.between("G000V", null, 2) shouldBe listOf("G000V01", "G000V02")
            Places.between(null, "G000V", 2) shouldBe listOf("G000Uzy", "G000Uzz")
            Places.between("z".repeat(7), null, 1) shouldBe listOf("z".repeat(7) + "V")
            Places.between(null, "0000001", 1) shouldBe listOf("0000000V")
        }

        test("between two places come the middle of the shortest texts, and none where there is no room") {
            Places.between("1", "3", 1) shouldBe listOf("2")
            Places.between("1", "2", 1) shouldBe listOf("1V")
            // Exactly one text of this length is between them.
            Places.between("1V", "3", 1) shouldBe listOf("2")
            Places.between("1", "1", 1) shouldBe null
            Places.between(null, LOWEST, 1) shouldBe null
            Places.between("1", "2", 0) shouldBe emptyList()
        }

        test("any places asked for are valid, in order and strictly between the ends") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val (low, high) =
                    List(2) { Places.ofStart(rnd.nextInt(0, 500)) }.sorted()
                val count = rnd.nextInt(1, 200)
                val made = Places.between(low, high.takeIf { it != low }, count)!!
                made.size shouldBe count
                made.all { PLACE.matches(it) } shouldBe true
                (listOf(low) + made).zipWithNext().all { (a, b) -> a < b } shouldBe true
                if (high != low) (made.last() < high) shouldBe true
            }
        }
    })
