package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** PLAN 3.3's read estimate (M2.md L20): whole numbers, every document a query returns and every rules read billed. */
class ReadEstimateTest :
    FunSpec({
        test("an overview open reads each list doc once and two rules reads for the shared query") {
            ReadEstimate.overviewOpen(own = 3, shared = 2, inHousehold = true) shouldBe 3 + 2 + 2
        }

        test("without a household there is no shared query and no rules read") {
            ReadEstimate.overviewOpen(own = 3, shared = 0, inHousehold = false) shouldBe 3
        }

        test("an open list reads the list doc, its items and the rules' reads of the list") {
            ReadEstimate.openList(items = 300, shared = false) shouldBe 1 + 300 + 1
            ReadEstimate.openList(items = 300, shared = true) shouldBe 1 + 300 + 3
        }

        test("a query that returns nothing is still billed one read (R1-04)") {
            ReadEstimate.overviewOpen(own = 0, shared = 0, inHousehold = false) shouldBe 1
            ReadEstimate.overviewOpen(own = 0, shared = 0, inHousehold = true) shouldBe 1 + 1 + 2
            ReadEstimate.openList(items = 0, shared = false) shouldBe 1 + 1 + 1
            ReadEstimate.openList(items = 0, shared = true) shouldBe 1 + 1 + 1 + 2
        }

        test("the export reads every list and its items once") {
            ReadEstimate.export(listOf(ReadEstimate.ExportList(2, false), ReadEstimate.ExportList(5, true))) shouldBe
                ReadEstimate.openList(2, false) + ReadEstimate.openList(5, true)
        }

        test("the PLAN 3.3 day: 10 users, 10 opens of a 300 item list and 10 overview opens, about 31k") {
            val day = ReadEstimate.day(users = 10, listOpens = 10, items = 300, overviewOpens = 10, lists = 3)
            day shouldBe 10 * (10 * ReadEstimate.openList(300, false) + 10 * ReadEstimate.overviewOpen(3, 0, false))
            day shouldBeGreaterThan 30_000
        }

        test("a list delete's pass reads the items once and the items query's rules reads (R1-05 of #840)") {
            ReadEstimate.deletePass(items = 7, shared = false) shouldBe 7 + 1
            ReadEstimate.deletePass(items = 7, shared = true) shouldBe 7 + 1 + 2
            ReadEstimate.deletePass(items = 0, shared = false) shouldBe 1 + 1
        }

        test("the resume's two flagged-list queries cost as the overview's, the shared one only in a household") {
            ReadEstimate.finishDeletes(own = 0, shared = 0, inHousehold = false) shouldBe 1
            ReadEstimate.finishDeletes(own = 0, shared = 0, inHousehold = true) shouldBe 1 + 1 + 2
            ReadEstimate.finishDeletes(own = 2, shared = 1, inHousehold = true) shouldBe 2 + 1 + 2
        }

        test("a pass costs one read more per item past the first, and an open of the list less its list doc") {
            checkAll(Arb.int(0..2_000), Arb.boolean()) { items, shared ->
                ReadEstimate.deletePass(items + 1, shared) shouldBe ReadEstimate.deletePass(items, shared) +
                    if (items == 0) 0 else 1
                ReadEstimate.deletePass(items, shared) shouldBe ReadEstimate.openList(items, shared) - 1
            }
        }

        test("the day grows with every input") {
            checkAll(Arb.int(1..20), Arb.int(1..20), Arb.int(1..500)) { users, opens, items ->
                val base = ReadEstimate.day(users, opens, items, 1, 1)
                ReadEstimate.day(users + 1, opens, items, 1, 1) shouldBeGreaterThan base
                ReadEstimate.day(users, opens + 1, items, 1, 1) shouldBeGreaterThan base
                ReadEstimate.day(users, opens, items + 1, 1, 1) shouldBeGreaterThan base
            }
        }
    })
