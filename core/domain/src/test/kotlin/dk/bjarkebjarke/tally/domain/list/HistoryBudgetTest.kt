package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

// trace: M3-12.1.2.1

/** M3-12.1.2.1, M3.md H16: how many entries of the history one phone deletes a day. */
class HistoryBudgetTest :
    FunSpec({
        /** The phone's file; a save lets others go on first, as a real one does. */
        class Store(
            var saved: DeletedEntries? = null,
        ) : DeletedEntriesStore {
            override suspend fun read() = saved.also { yield() }

            override suspend fun save(deleted: DeletedEntries) {
                yield()
                saved = deleted
            }
        }

        /** A file whose calls end in any order, as on a real dispatcher's threads: each takes the next of [takes]. */
        class Slow(
            var saved: DeletedEntries?,
            vararg takes: Long,
        ) : DeletedEntriesStore {
            private val takes = takes.iterator()

            override suspend fun read() = saved.also { delay(takes.next()) }

            override suspend fun save(deleted: DeletedEntries) {
                delay(takes.next())
                saved = deleted
            }
        }

        val day = LocalDate.of(2027, 1, 15)
        val noon = Instant.parse("2027-01-15T20:00:00Z") // in California, where the limits' day ends

        test("a page gets what is left of the day's limit, and null once that is nothing") {
            val limits = listOf(HistoryBudget.A_DAY to 2_000, HistoryBudget.WITH_ACCOUNT to 5_000)
            for ((limit, most) in limits) {
                val pages =
                    listOf(0 to 10, most - 11 to 10, most - 10 to 10, most - 9 to 9, most - 1 to 1, most to null)
                for ((used, granted) in pages) {
                    withClue("$used of $most") {
                        val store = Store(DeletedEntries(day, used))
                        HistoryBudget(store) { noon }.take(10, limit) shouldBe granted
                        store.saved shouldBe DeletedEntries(day, used + (granted ?: 0))
                    }
                }
            }
        }

        test("a page without entries is free, also with nothing left, but not once the day is over") {
            // more than a day's, as an account was deleted today
            val budget = HistoryBudget(Store(DeletedEntries(day, HistoryBudget.A_DAY + 1))) { noon }
            budget.take(0, HistoryBudget.A_DAY) shouldBe 0
            budget.take(1, HistoryBudget.A_DAY) shouldBe null
            budget.take(1, HistoryBudget.WITH_ACCOUNT) shouldBe 1
            budget.over() shouldBe false
            budget.end()
            budget.over() shouldBe true
            budget.take(0, HistoryBudget.A_DAY) shouldBe null
            budget.take(1, HistoryBudget.WITH_ACCOUNT) shouldBe null
        }

        // trace: M3-13 ITEM-06.12
        test("another person's list takes nothing of an account deletion's day, and a log without entries may go") {
            for (used in listOf(0, 1, HistoryBudget.WITH_ACCOUNT)) {
                val store = Store(DeletedEntries(day, used))
                val budget = HistoryBudget(store) { noon }
                budget.take(1, HistoryBudget.OF_ANOTHER) shouldBe null
                budget.take(0, HistoryBudget.OF_ANOTHER) shouldBe 0
                store.saved shouldBe DeletedEntries(day, used)
                budget.over() shouldBe false
            }
        }

        test("the count and the end of a day outlive the process, till midnight in California, summer and winter") {
            val nights = listOf("2027-01-16T08:00:00Z", "2027-07-16T07:00:00Z").map(Instant::parse)
            for (night in nights) {
                val store = Store()
                val before = night.minusNanos(1)
                HistoryBudget(store) { before }.take(1_999, HistoryBudget.A_DAY) shouldBe 1_999
                HistoryBudget(store) { before }.take(2, HistoryBudget.A_DAY) shouldBe 1
                HistoryBudget(store) { before }.end()
                HistoryBudget(store) { before }.over() shouldBe true
                HistoryBudget(store) { night }.over() shouldBe false
                HistoryBudget(store) { night }.take(10, HistoryBudget.A_DAY) shouldBe 10
            }
        }

        test("a page that is not answered over midnight ends the new day, as nothing may be queued behind it") {
            var now = Instant.parse("2027-01-16T07:59:45Z")
            val budget = HistoryBudget(Store()) { now }
            budget.take(10, HistoryBudget.A_DAY) shouldBe 10
            now += budget.answerIn
            budget.end()
            budget.over() shouldBe true
            now += Duration.ofDays(1)
            budget.over() shouldBe false
        }

        test("a page taken as the day changes counts on the day it was taken") {
            val times = mutableListOf(Instant.parse("2027-01-16T07:59:59Z"), Instant.parse("2027-01-16T08:00:00Z"))
            val store = Store(DeletedEntries(day, 1_990))
            HistoryBudget(store) { if (times.size > 1) times.removeAt(0) else times.first() }
                .take(10, HistoryBudget.A_DAY) shouldBe 10
            store.saved shouldBe DeletedEntries(day, 2_000)
        }

        test("a count of a later day, as the phone's clock was wrong, holds nothing up") {
            val store = Store(DeletedEntries(day.plusYears(1), HistoryBudget.A_DAY))
            HistoryBudget(store) { noon }.take(10, HistoryBudget.A_DAY) shouldBe 10
            store.saved shouldBe DeletedEntries(day, 10)
        }

        test("a page has 30 seconds to be answered") {
            HistoryBudget().answerIn shouldBe Duration.ofSeconds(30)
        }

        test("without a store, or with one that cannot save, the count holds as long as the process") {
            val broken =
                object : DeletedEntriesStore {
                    override suspend fun read() = null

                    override suspend fun save(deleted: DeletedEntries) = Unit
                }
            for (store in listOf(null, broken)) {
                val budget = HistoryBudget(store) { noon }
                budget.take(1_995, HistoryBudget.A_DAY) shouldBe 1_995
                budget.take(10, HistoryBudget.A_DAY) shouldBe 5
                budget.take(10, HistoryBudget.A_DAY) shouldBe null
            }
        }

        test("passes side by side never delete more than the limit together") {
            runTest {
                val budget = HistoryBudget(Store(DeletedEntries(day, 1_905))) { noon }
                val granted = List(20) { async { budget.take(10, HistoryBudget.A_DAY) ?: 0 } }.awaitAll()
                granted.sum() shouldBe 95
            }
        }

        test("the end of a day that comes while a page is counted stands, also in a new process") {
            runTest {
                val store = Slow(null, 1, 100, 1, 1) // the page's read and save, the save of the end, the new process
                val budget = HistoryBudget(store) { noon }
                val page = launch { budget.take(10, HistoryBudget.A_DAY) }
                delay(50)
                budget.end()
                page.join()
                HistoryBudget(store) { noon }.over() shouldBe true
            }
        }

        test("a look at whether the day is over, beside a page, does not take back the count of the page") {
            runTest {
                val store = Slow(DeletedEntries(day, 1_990), 100, 1, 1, 1) // the look's read, then those of the pages
                val budget = HistoryBudget(store) { noon }
                val look = launch { budget.over() }
                delay(1)
                budget.take(10, HistoryBudget.A_DAY) shouldBe 10
                look.join()
                budget.take(10, HistoryBudget.A_DAY) shouldBe null
            }
        }

        test("over any pages, days and restarts, no day has more than the limit, and none stops before it") {
            val step = Arb.pair(Arb.int(0..900), Arb.element("page", "page", "account", "tomorrow", "restart"))
            checkAll(Arb.list(step, 0..40)) { steps ->
                val store = Store()
                var now = noon
                var budget = HistoryBudget(store) { now }
                var used = 0
                for ((entries, what) in steps) {
                    when (what) {
                        "tomorrow" -> {
                            now += Duration.ofDays(1)
                            used = 0
                        }

                        "restart" -> {
                            budget = HistoryBudget(store) { now }
                        }

                        else -> {
                            val limit = if (what == "page") HistoryBudget.A_DAY else HistoryBudget.WITH_ACCOUNT
                            val before = used
                            val granted = budget.take(entries, limit)
                            used += granted ?: 0
                            used shouldBeLessThanOrEqual maxOf(limit, before)
                            if ((granted ?: 0) < entries) used shouldBe maxOf(limit, before)
                        }
                    }
                }
            }
        }
    })
