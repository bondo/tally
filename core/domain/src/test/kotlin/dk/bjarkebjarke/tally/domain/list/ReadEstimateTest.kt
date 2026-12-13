package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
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

        test("the anonymise of a shared list adds its members query, each page's rules reads and each nulled uid's") {
            val base = ReadEstimate.openList(items = 300, shared = true)
            ReadEstimate.openList(items = 300, shared = true, members = 4, pages = 2, nulled = 3) shouldBe
                base + (4 + 2) + 2 * (1 + 2) + 3
            // every uid the creator's or the caller's: no members query, no page (#849)
            ReadEstimate.openList(items = 300, shared = true, members = 0) shouldBe base
        }

        test("the anonymise of a private list reads no members and no member doc per nulled uid") {
            ReadEstimate.openList(items = 5, shared = false, pages = 1, nulled = 2) shouldBe
                ReadEstimate.openList(items = 5, shared = false) + 1
        }

        test("the anonymise's reads grow with the members read, the pages and the nulled uids of a shared list") {
            checkAll(Arb.int(0..50), Arb.int(0..20), Arb.int(0..60)) { members, pages, nulled ->
                val base = ReadEstimate.openList(10, true, members, pages, nulled)
                ReadEstimate.openList(10, true, members + 1, pages, nulled) shouldBeGreaterThan base
                ReadEstimate.openList(10, true, members, pages + 1, nulled) shouldBeGreaterThan base
                ReadEstimate.openList(10, true, members, pages, nulled + 1) shouldBeGreaterThan base
            }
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

        test("the day grows with every input") {
            checkAll(Arb.int(1..20), Arb.int(1..20), Arb.int(1..500)) { users, opens, items ->
                val base = ReadEstimate.day(users, opens, items, 1, 1)
                ReadEstimate.day(users + 1, opens, items, 1, 1) shouldBeGreaterThan base
                ReadEstimate.day(users, opens + 1, items, 1, 1) shouldBeGreaterThan base
                ReadEstimate.day(users, opens, items + 1, 1, 1) shouldBeGreaterThan base
            }
        }
    })
