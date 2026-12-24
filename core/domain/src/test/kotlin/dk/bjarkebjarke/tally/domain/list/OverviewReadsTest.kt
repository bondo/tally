package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-152 LIST-01.3
// trace: M2-269.1 LIST-01.9 LIST-01.10 LIST-01.11 LIST-01.12 LIST-01.13

private val mine = TallyList("a", ListKind.PLAIN, "a", "u", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

/** What a query said: it failed, or it answered from the phone's copy or from the server. */
private enum class Said { FAILED, COPY, SERVER }

private fun read(
    query: String,
    said: Said,
    lists: List<TallyList> = emptyList(),
) = QueryRead(query, lists.takeUnless { said == Said.FAILED }, fromServer = said == Said.SERVER)

/** The oracle: a query is unread while the last thing it said that was not the phone's copy was "failed". */
private fun unread(history: List<Said>) = history.lastOrNull { it != Said.COPY } == Said.FAILED

/** LIST-01.9 to .13: which of the two queries are unread, over a run of answers, and what the screen is told. */
class OverviewReadsTest :
    FunSpec({
        test("over any run of answers: the lists read, the marks, and when there is no overview") {
            val said = Arb.enum<Said>()
            checkAll(Arb.list(Arb.pair(said, said), 1..8), Arb.list(said, 0..1)) { run, ownHasList ->
                val reads = OverviewReads()
                val rows = ownHasList.map { mine }
                val theirs = mine.copy(id = "b")
                run.forEachIndexed { index, (own, shared) ->
                    val seen = run.take(index + 1)
                    val partial = unread(seen.map { it.first }) || unread(seen.map { it.second })
                    val lists =
                        (if (own == Said.FAILED) emptyList() else rows) +
                            (if (shared == Said.FAILED) emptyList() else listOf(theirs))
                    val expected =
                        ListsOverview(
                            lists,
                            partial,
                            answered = Said.FAILED in listOf(own, shared) || (own == shared && own == Said.SERVER),
                            householdFailed = shared == Said.FAILED,
                        ).takeUnless { partial && lists.isEmpty() }
                    reads.overview(read("own", own, rows), read("shared", shared, listOf(theirs))) shouldBe expected
                }
            }
        }

        test("a failed query with only a list being deleted beside it is no overview") {
            val own = read("own", Said.SERVER, listOf(mine.copy(deleting = true)))
            OverviewReads().overview(own, read("shared/h1", Said.FAILED)) shouldBe null
        }

        test("a mark is one query's: another household, or none, starts clean, and the first one's stays") {
            val reads = OverviewReads()
            val own = read("own", Said.SERVER, listOf(mine))
            reads.overview(own, read("shared/h1", Said.FAILED))!!.partial shouldBe true
            reads.overview(own, read("shared/h2", Said.COPY))!!.partial shouldBe false
            reads.overview(own, null) shouldBe ListsOverview(listOf(mine))
            reads.overview(own, read("shared/h1", Said.COPY))!!.partial shouldBe true
            reads.overview(own, read("shared/h1", Said.SERVER))!!.partial shouldBe false
        }
    })
