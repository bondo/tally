package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-152 LIST-01.3
// trace: M2-269.1 LIST-01.9 LIST-01.11 LIST-01.12 LIST-01.13

private fun list(
    id: String,
    deleting: Boolean = false,
) = TallyList(id, ListKind.PLAIN, id, "u", null, Instant.EPOCH, Instant.EPOCH, 0, 0, deleting)

private val listsArb: Arb<List<TallyList>> =
    Arb.list(Arb.int(0..6), 0..4).map { ids -> ids.map { list("l$it") } }

/** What a query said: it failed, or it answered from the phone's copy or from the server. */
private enum class Said { FAILED, COPY, SERVER }

private fun read(
    query: String,
    said: Said,
    lists: List<TallyList> = emptyList(),
) = QueryRead(query, lists.takeUnless { said == Said.FAILED }, fromServer = said == Said.SERVER)

private val saidArb = Arb.enum<Said>()

/** The oracle: a query is unread while the last thing it said that was not the phone's copy was "failed". */
private fun unread(history: List<Said>) = history.lastOrNull { it != Said.COPY } == Said.FAILED

/** LIST-01.9 to .13: which of the two queries are unread, over a run of answers, and what the screen is told. */
class OverviewReadsTest :
    FunSpec({
        test("a failed query stays marked until the server answers it; the phone's copy changes nothing") {
            checkAll(Arb.list(Arb.pair(saidArb, saidArb), 1..8)) { run ->
                val reads = OverviewReads()
                run.forEachIndexed { index, (own, shared) ->
                    val seen = run.take(index + 1)
                    val partial = unread(seen.map { it.first }) || unread(seen.map { it.second })
                    val overview = reads.overview(read("own", own, listOf(list("a"))), read("shared", shared))
                    // With own failed and nothing else to show there is no overview at all.
                    if (own != Said.FAILED) overview!!.partial shouldBe partial
                }
            }
        }

        test("the lists are what was read, and there is no overview for a marked query with no list to show") {
            checkAll(listsArb.orNull(), listsArb.orNull(), Arb.boolean()) { own, shared, failedBefore ->
                val reads = OverviewReads()
                if (failedBefore) reads.overview(read("own", Said.FAILED), read("shared", Said.SERVER))
                val ownRead = QueryRead("own", own, fromServer = false)
                val sharedRead = QueryRead("shared", shared, fromServer = true)
                val visible = ListOverview.visible(own.orEmpty(), shared.orEmpty())
                val partial = own == null || shared == null || failedBefore
                val overview = reads.overview(ownRead, sharedRead)
                if (partial && visible.isEmpty()) {
                    overview shouldBe null
                } else {
                    overview!!.lists shouldBe visible
                    overview.partial shouldBe partial
                }
            }
        }

        test("it is answered once the server answered both queries or one failed") {
            checkAll(saidArb, saidArb) { own, shared ->
                val overview =
                    OverviewReads().overview(
                        read("own", own, listOf(list("a"))),
                        read("shared", shared, listOf(list("b"))),
                    )
                val failed = own == Said.FAILED || shared == Said.FAILED
                if (own == Said.FAILED && shared == Said.FAILED) {
                    overview shouldBe null
                } else {
                    overview!!.answered shouldBe (failed || (own == Said.SERVER && shared == Said.SERVER))
                    overview.householdFailed shouldBe (shared == Said.FAILED)
                    overview.checking shouldBe false
                }
            }
        }

        test("outside a household there is one query, and no mark of a household's counts") {
            val reads = OverviewReads()
            reads.overview(read("own", Said.SERVER, listOf(list("a"))), read("shared/h1", Said.FAILED))
            reads.overview(read("own", Said.SERVER, listOf(list("a"))), null) shouldBe
                ListsOverview(listOf(list("a")))
            reads.overview(read("own", Said.SERVER), null) shouldBe ListsOverview(emptyList())
        }

        test("a mark is one query's: another household's read starts clean, and the first one's stays") {
            val reads = OverviewReads()
            val own = read("own", Said.SERVER, listOf(list("a")))
            reads.overview(own, read("shared/h1", Said.FAILED))!!.partial shouldBe true
            reads.overview(own, read("shared/h2", Said.COPY))!!.partial shouldBe false
            reads.overview(own, read("shared/h1", Said.COPY))!!.partial shouldBe true
            reads.overview(own, read("shared/h1", Said.SERVER))!!.partial shouldBe false
        }

        test("an empty copy of a query that failed is not an empty overview (LIST-01.13)") {
            val reads = OverviewReads()
            reads.overview(read("own", Said.FAILED), null) shouldBe null
            reads.overview(read("own", Said.COPY), null) shouldBe null
            reads.overview(read("own", Said.SERVER), null) shouldBe ListsOverview(emptyList())
        }

        test("an empty copy alone is an empty overview: offline is not a failed read (LIST-01.12)") {
            OverviewReads().overview(read("own", Said.COPY), read("shared", Said.COPY)) shouldBe
                ListsOverview(emptyList(), answered = false)
        }
    })
