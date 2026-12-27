package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-344 ITEM-04.1

private fun item(
    id: String,
    have: Boolean = false,
) = ListItem(id, "n$id", have, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u")

private val readArb: Arb<List<ListItem>> =
    Arb
        .list(Arb.element("1", "2", "3", "4"), 0..4)
        .map { it.distinct() }
        .let { ids -> Arb.list(ids, 2..2) }
        .map { it.first() }
        .let { ids -> ids.map { list -> list.map { item(it) } } }

class KeptItemsTest :
    FunSpec({
        test("what is kept equals what was read, in its order") {
            checkAll(Arb.list(readArb, 1..5), Arb.boolean()) { reads, have ->
                val kept = KeptItems()
                reads.forEach { read ->
                    val now = read.map { it.copy(have = have) }
                    kept.keep(read) shouldBe read
                    kept.keep(now) shouldBe now
                }
            }
        }

        test("a read that says the same gives the same list") {
            val kept = KeptItems()
            val first = kept.keep(listOf(item("1"), item("2")))
            kept.keep(listOf(item("1"), item("2"))) shouldBeSameInstanceAs first
        }

        test("an unchanged item stays the same object, a changed one does not") {
            val kept = KeptItems()
            val first = kept.keep(listOf(item("1"), item("2")))
            val next = kept.keep(listOf(item("3"), item("2"), item("1", have = true)))
            next[1] shouldBeSameInstanceAs first[1]
            next[2] shouldNotBeSameInstanceAs first[0]
            next[2].have shouldBe true
        }
    })
