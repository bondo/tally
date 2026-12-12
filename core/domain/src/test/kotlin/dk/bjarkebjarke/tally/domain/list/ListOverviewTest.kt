package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-05 LIST-01.1

private fun list(
    id: String,
    deleting: Boolean = false,
    sharedWith: String? = null,
) = TallyList(id, ListKind.PLAIN, id, "u", sharedWith, Instant.EPOCH, Instant.EPOCH, 0, 0, deleting)

private val listsArb: Arb<List<TallyList>> =
    Arb.list(Arb.int(0..6), 0..8).map { ids -> ids.map { list("l$it") } }

/** The overview of M2.md L19 and PLAN 3.1 LIST-01: the two queries' lists as one, deleting lists hidden. */
class ListOverviewTest :
    FunSpec({
        test("a list both queries return (own and shared with my household) appears once") {
            ListOverview
                .visible(listOf(list("a", sharedWith = "h")), listOf(list("a", sharedWith = "h")))
                .map { it.id }
                .shouldContainExactly("a")
        }

        test("a list being deleted is hidden (L4), also when only the shared query returns it") {
            ListOverview.visible(listOf(list("a", deleting = true)), listOf(list("b", deleting = true))) shouldBe
                emptyList()
        }

        test("own lists come before shared ones, each in the order given") {
            ListOverview
                .visible(listOf(list("b"), list("a")), listOf(list("d", sharedWith = "h"), list("c", sharedWith = "h")))
                .map { it.id }
                .shouldContainExactly("b", "a", "d", "c")
        }

        test("no id twice, no deleting list, every other id of either query kept") {
            // One document is the same in both queries, so a list is deleting in both or in neither.
            fun mark(lists: List<TallyList>) = lists.map { it.copy(deleting = it.id.hashCode() % 2 == 0) }
            checkAll(listsArb, listsArb) { own, shared ->
                val a = mark(own)
                val b = mark(shared)
                val result = ListOverview.visible(a, b)
                result.map { it.id } shouldBe result.map { it.id }.distinct()
                result.none { it.deleting } shouldBe true
                result.map { it.id }.toSet() shouldBe (a + b).filterNot { it.deleting }.map { it.id }.toSet()
            }
        }

        test("neither query returns anything") {
            ListOverview.visible(emptyList(), emptyList()) shouldBe emptyList()
        }
    })
