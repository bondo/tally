package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ReadEstimate.AnonymiseRun
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** PLAN 3.3's read estimate (M2.md L20): whole numbers, every document a query returns and every rules read billed. */
class ReadEstimateTest :
    FunSpec({
        test("an overview open reads my lists, the lists others share and two rules reads") {
            ReadEstimate.overviewOpen(own = 3, shared = 2, inHousehold = true) shouldBe 3 + 2 + 2
        }

        test("without a household there is no shared query and no rules read") {
            ReadEstimate.overviewOpen(own = 3, shared = 0, inHousehold = false) shouldBe 3
        }

        // trace: M2-345
        test("a list I made and share is returned by both queries, so it is billed twice") {
            ReadEstimate.overviewOpen(own = 3, shared = 2, inHousehold = true, ownShared = 1) shouldBe 3 + (2 + 1) + 2
            // the only list the household's query returns is mine: no empty answer on top
            ReadEstimate.overviewOpen(own = 1, shared = 0, inHousehold = true, ownShared = 1) shouldBe 1 + 1 + 2
            ReadEstimate.resumeStart(own = 1, shared = 0, inHousehold = true, ownShared = 1) shouldBe 1 + 1 + 2
        }

        // trace: M2-345
        test("each of my shared lists adds one read, past the empty answer's") {
            checkAll(Arb.int(1..50), Arb.int(0..50)) { own, shared ->
                val none = ReadEstimate.overviewOpen(own, shared, true)
                val empty = if (shared == 0) 1 else 0
                for (mine in 1..own) {
                    ReadEstimate.overviewOpen(own, shared, true, mine) shouldBe none + mine - empty
                }
            }
        }

        // trace: M2-345
        test("only my own lists can be shared by me, and only in a household") {
            shouldThrow<IllegalArgumentException> { ReadEstimate.overviewOpen(1, 0, true, ownShared = 2) }
            shouldThrow<IllegalArgumentException> { ReadEstimate.overviewOpen(1, 0, true, ownShared = -1) }
            shouldThrow<IllegalArgumentException> { ReadEstimate.overviewOpen(1, 0, false, ownShared = 1) }
        }

        // trace: M3-24.6
        test("a change costs each phone on the Lists screen the list doc and two rules reads, 3,000 a day") {
            ReadEstimate.overviewChange(phones = 0) shouldBe 0
            ReadEstimate.overviewChange(phones = 1) shouldBe 3
            // M3.md section 2: two phones with the list open and not listening save 6 of a change's reads
            500 * ReadEstimate.overviewChange(phones = 2) shouldBe 3_000
        }

        test("an open list reads the list doc, its items and the rules' reads of the list") {
            ReadEstimate.openList(items = 300, shared = false) shouldBe 1 + 300 + 1
            ReadEstimate.openList(items = 300, shared = true) shouldBe 1 + 300 + 3
        }

        // trace: M2-270.5.1
        test("a list in My order adds its order document and the rules' reads of the list, a list in today's none") {
            ReadEstimate.openOrder(shared = false) shouldBe 1 + 1
            ReadEstimate.openOrder(shared = true) shouldBe 1 + 3
        }

        test("the anonymise of a shared list adds its members query, each page's rules reads and each nulled uid's") {
            val base = ReadEstimate.openList(items = 300, shared = true)
            ReadEstimate.openList(300, true, AnonymiseRun(members = 4, pages = 2, nulled = 3)) shouldBe
                base + (4 + 2) + 2 * (1 + 2) + 3
            // every uid the creator's or the caller's: no members query, no page (#849)
            ReadEstimate.openList(300, true, AnonymiseRun(members = 0)) shouldBe base
        }

        test("the anonymise of a private list reads no members and no member doc per nulled uid") {
            ReadEstimate.openList(5, false, AnonymiseRun(members = 3, pages = 1, nulled = 2)) shouldBe
                ReadEstimate.openList(items = 5, shared = false) + 1
        }

        test("each read again reads at most the list doc, a page's items and its former uids' member docs") {
            val run = AnonymiseRun(members = 4, pages = 2, nulled = 3)
            // per document at most the rules' read of the list doc and, on a shared list, the household's two
            ReadEstimate.openList(300, true, run.copy(rereads = 2)) shouldBe
                ReadEstimate.openList(300, true, run) + 2 * (1 + 3 + 2 * 3) * (1 + 1 + 2)
            ReadEstimate.openList(5, false, AnonymiseRun(rereads = 1)) shouldBe
                ReadEstimate.openList(5, false) + (1 + 3) * (1 + 1)
        }

        test("each nulled item the open list's own listener returns again is one more read (S1-01)") {
            val run = AnonymiseRun(members = 4, pages = 2, nulled = 3)
            ReadEstimate.openList(300, true, run.copy(returned = 5)) shouldBe ReadEstimate.openList(300, true, run) + 5
            ReadEstimate.openList(5, false, AnonymiseRun(pages = 1, returned = 3)) shouldBe
                ReadEstimate.openList(5, false, AnonymiseRun(pages = 1)) + 3
        }

        test("the anonymise's reads grow with each count on a shared list, and no count is negative") {
            checkAll(Arb.int(0..50), Arb.int(0..20), Arb.int(0..60), Arb.int(0..2)) { members, pages, nulled, rereads ->
                val returned = nulled.coerceAtMost(pages * FormerMembers.PAGE)
                val run = AnonymiseRun(members, pages, nulled, rereads, returned)
                val base = ReadEstimate.openList(10, true, run)
                ReadEstimate.openList(10, true, run.copy(members = members + 1)) shouldBeGreaterThan base
                ReadEstimate.openList(10, true, run.copy(pages = pages + 1)) shouldBeGreaterThan base
                ReadEstimate.openList(10, true, run.copy(nulled = nulled + 1)) shouldBeGreaterThan base
                ReadEstimate.openList(10, true, run.copy(rereads = rereads + 1)) shouldBeGreaterThan base
                if (returned < pages * FormerMembers.PAGE) {
                    ReadEstimate.openList(10, true, run.copy(returned = returned + 1)) shouldBeGreaterThan base
                }
            }
            shouldThrow<IllegalArgumentException> { AnonymiseRun(nulled = -1) }
            shouldThrow<IllegalArgumentException> { AnonymiseRun(returned = -1) }
            // a page nulls at most a page of items, so the listener returns at most that many per page
            shouldThrow<IllegalArgumentException> { AnonymiseRun(pages = 1, returned = FormerMembers.PAGE + 1) }
        }

        test("a query that returns nothing is still billed one read (R1-04)") {
            ReadEstimate.overviewOpen(own = 0, shared = 0, inHousehold = false) shouldBe 1
            ReadEstimate.overviewOpen(own = 0, shared = 0, inHousehold = true) shouldBe 1 + 1 + 2
            ReadEstimate.openList(items = 0, shared = false) shouldBe 1 + 1 + 1
            ReadEstimate.openList(items = 0, shared = true) shouldBe 1 + 1 + 1 + 2
        }

        test(
            "a delete pass reads the items once with the list's rules reads, each page and the list delete reads rules",
        ) {
            // own list: the list; items query 1 + n + 1 rules read; each page batch reads the list once; no household
            ReadEstimate.deletePass(items = 12, shared = false) shouldBe 1 + (12 + 1) + 3 * 1
            // shared: the household's two on the list, on the query, on each page and on the list delete (S1-01)
            ReadEstimate.deletePass(items = 12, shared = true) shouldBe (1 + 2) + (12 + 1 + 2) + 3 * (1 + 2) + 2
            // the 2,000-item shared list: 2,003 query reads and 1,200 rules reads of the 400 pages
            ReadEstimate.deletePass(items = 2000, shared = true) shouldBe 3 + 2003 + 1200 + 2
        }

        // trace: M2-270.7
        test("the delete of a list's order costs the rules' read of the list, once a pass") {
            for (shared in listOf(false, true)) {
                for (passes in 1..3) {
                    ReadEstimate.deletePass(12, shared, passes, ordered = true) shouldBe
                        ReadEstimate.deletePass(12, shared, passes) + passes
                }
            }
        }

        // trace: M3-12.1.1
        test("the delete of a list's history reads each entry once, and the rules' reads of each page") {
            fun history(
                shared: Boolean,
                vararg logs: Int,
            ) = ReadEstimate.deletePass(12, shared, logs = logs.toList()) - ReadEstimate.deletePass(12, shared)

            // the creator: the logs 2 + 1; 12 entries on 2 pages, each 2 rules reads for the query and 1 for the batch
            history(false, 12, 3) shouldBe (2 + 1) + (12 + 2 * 3) + (3 + 3)
            // a full page is followed by an empty one, billed as one read
            history(false, 10) shouldBe (1 + 1) + (10 + 1 + 2 * 3)
            // a member: the household's two on each, 5 entries a page, and two on the write that ends it
            history(true, 12) shouldBe (1 + 3) + (12 + 3 * (4 + 3)) + 2
            history(false) shouldBe 1 + 1
            ReadEstimate.deletePass(12, false, passes = 2, logs = listOf(3)) shouldBe
                ReadEstimate.deletePass(12, false, passes = 2) + 2 * history(false, 3)
            // H16: a year at 50 changes a day, 23,731 of the 50,000 reads a day of all users
            history(false, 18_250) shouldBe (1 + 1) + (18_250 + 1 + 1_826 * 3)
        }

        test("an empty list's pass is still billed one read for the query and has no page") {
            ReadEstimate.deletePass(items = 0, shared = false) shouldBe 1 + 1 + 1
            ReadEstimate.deletePass(items = 0, shared = true) shouldBe 3 + 1 + 1 + 2 + 2
        }

        test("each retry reads the pass again") {
            // each retry first re-reads the list: 1 doc, plus the household's two when shared (R1-01)
            ReadEstimate.deletePass(items = 0, shared = false, passes = 2) shouldBe 3 + 1 + 3
            ReadEstimate.deletePass(items = 0, shared = true, passes = 2) shouldBe 9 + 3 + 9
            ReadEstimate.deletePass(items = 12, shared = true, passes = 3) shouldBe
                3 * ReadEstimate.deletePass(items = 12, shared = true) + 2 * (1 + 2)
            shouldThrow<IllegalArgumentException> { ReadEstimate.deletePass(items = 1, shared = false, passes = 0) }
            shouldThrow<IllegalArgumentException> { ReadEstimate.deletePass(items = -1, shared = false) }
            shouldThrow<IllegalArgumentException> { ReadEstimate.deletePass(items = 2001, shared = false) }
        }

        // trace: M3-13
        test("an account deletion reads one document a list to find the own logs, more only where there are more") {
            listOf(0, 1, 2).map(ReadEstimate::closeOwnLogs) shouldBe listOf(1, 1, 2)
        }

        // trace: M3-13.1
        test("the open list reads 12 documents for a person who is gone from a shared list, 5 from a private one") {
            ReadEstimate.closeFormerLogs(people = 1, logs = 1, shared = true) shouldBe 8 + 4
            ReadEstimate.closeFormerLogs(people = 2, logs = 3, shared = false) shouldBe 2 * 4 + 3
        }

        test("the start-time resume's two queries are billed as the overview's two") {
            ReadEstimate.resumeStart(own = 0, shared = 0, inHousehold = false) shouldBe 1
            ReadEstimate.resumeStart(own = 1, shared = 2, inHousehold = true) shouldBe
                ReadEstimate.overviewOpen(1, 2, true)
        }

        test("a delete pass grows with items, and a shared list costs more than an own one") {
            checkAll(Arb.int(0..1999), Arb.int(1..3)) { items, passes ->
                val own = ReadEstimate.deletePass(items, false, passes)
                val shared = ReadEstimate.deletePass(items, true, passes)
                shared shouldBeGreaterThan own
                ReadEstimate.deletePass(items + 1, false, passes) shouldBeGreaterThan own
                ReadEstimate.deletePass(items + 1, true, passes) shouldBeGreaterThan shared
                ReadEstimate.deletePass(items, true, passes + 1) shouldBeGreaterThan shared
            }
        }

        test("the export reads every list and its items once") {
            ReadEstimate.export(listOf(ReadEstimate.ExportList(2, false), ReadEstimate.ExportList(5, true))) shouldBe
                ReadEstimate.openList(2, false) + ReadEstimate.openList(5, true)
        }

        // trace: M2-270.7.1
        test("the export reads the order document of a list in My order, with its rules' reads") {
            ReadEstimate.export(listOf(ReadEstimate.ExportList(2, shared = false, hand = true))) shouldBe
                ReadEstimate.openList(2, false) + 2
            ReadEstimate.export(listOf(ReadEstimate.ExportList(2, shared = true, hand = true))) shouldBe
                ReadEstimate.openList(2, true) + 4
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
