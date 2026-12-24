package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

// trace: M2-197.1.2 LIST-05.4

private val idArb = Arb.string(20, Codepoint.alphanumeric())

private val wrongEntryArb: Arb<Any?> =
    Arb.element(null, 7L, true, "", "a".repeat(19), "a".repeat(21), "a".repeat(19) + ",", emptyList<String>())

/** M2-197.1.2 (M2.md 8.2): what the stored `pinned` field reads as. */
class PinnedIdsTest :
    FunSpec({
        test("a list of list ids reads as those ids, a repeated one once") {
            checkAll(Arb.list(idArb, 0..12)) { ids -> pinnedIds(ids + ids) shouldBe ids.toSet() }
        }

        test("a missing field or one of another type reads as none") {
            listOf(null, "a".repeat(20), 7L, true, mapOf("a".repeat(20) to true)).forEach {
                pinnedIds(it) shouldBe emptySet()
            }
        }

        test("a field with one wrong entry anywhere reads as none") {
            checkAll(Arb.list(idArb, 0..6), wrongEntryArb, Arb.int(0..6)) { ids, wrong, at ->
                val stored = ids.toMutableList<Any?>().apply { add(at.coerceAtMost(size), wrong) }
                pinnedIds(stored) shouldBe emptySet()
            }
        }
    })
