package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.triple
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-198.1 LIST-07.1 LIST-07.2 LIST-07.3

private fun of(
    id: String,
    kind: ListKind,
    updated: Long = 0,
    deleting: Boolean = false,
) = TallyList(id, kind, "n$updated", "me", null, Instant.EPOCH, Instant.ofEpochSecond(updated), 0, 0, deleting)

private val listsArb =
    Arb.list(Arb.triple(Arb.element(ListKind.entries), Arb.int(0..5), Arb.boolean()), 0..12).map { drawn ->
        drawn.mapIndexed { i, (kind, updated, deleting) -> of("i$i", kind, updated.toLong(), deleting) }
    }

private fun rows(
    lists: List<TallyList>,
    sort: ListSort,
    filter: ListTypeFilter,
) = ListRows.of(lists.shownBy(filter), emptyMap(), "me", emptyMap(), sort).map { it.id }

/** M2-198.1 (LIST-07): the Lists screen shows all lists or one type of them. */
class ListTypeFilterTest :
    FunSpec({
        test("each type has a filter of its own, and All lets every type through") {
            ListTypeFilter.entries.mapNotNull { it.kind } shouldBe ListKind.entries
            ListKind.entries.forEach { ListTypeFilter.ALL.shows(it) shouldBe true }
            ListTypeFilter.PLAIN.shows(ListKind.PLAIN) shouldBe true
            ListTypeFilter.PLAIN.shows(ListKind.COLLECTION) shouldBe false
            ListTypeFilter.COLLECTION.shows(ListKind.COLLECTION) shouldBe true
            ListTypeFilter.COLLECTION.shows(ListKind.PLAIN) shouldBe false
        }

        test("a stored name is read back, and anything unknown or missing is All") {
            ListTypeFilter.entries.forEach { ListTypeFilter.fromStored(it.stored) shouldBe it }
            listOf(null, "", "trip", "PLAIN").forEach { ListTypeFilter.fromStored(it) shouldBe ListTypeFilter.ALL }
        }

        test("property: the rows are the unfiltered rows of that type, in the same order, with none lost") {
            checkAll(listsArb, Arb.element(ListSort.entries), Arb.element(ListTypeFilter.entries)) { lists, sort, f ->
                val kinds = lists.associate { it.id to it.kind }
                rows(lists, sort, f) shouldBe
                    rows(lists, sort, ListTypeFilter.ALL).filter { f.shows(kinds.getValue(it)) }
            }
        }

        test("a filter hides every list only when there are lists to show and none is of its type") {
            val plain = of("a", ListKind.PLAIN)
            hidesEveryList(listOf(plain), ListTypeFilter.COLLECTION) shouldBe true
            hidesEveryList(listOf(plain), ListTypeFilter.PLAIN) shouldBe false
            hidesEveryList(listOf(plain), ListTypeFilter.ALL) shouldBe false
            hidesEveryList(emptyList(), ListTypeFilter.COLLECTION) shouldBe false
            hidesEveryList(listOf(of("b", ListKind.PLAIN, deleting = true)), ListTypeFilter.COLLECTION) shouldBe false
        }

        test("property: a filter hides every list exactly when the rows are empty and the unfiltered rows are not") {
            checkAll(listsArb, Arb.element(ListTypeFilter.entries)) { lists, filter ->
                hidesEveryList(lists, filter) shouldBe
                    (
                        rows(lists, ListSort.NAME, filter).isEmpty() &&
                            rows(lists, ListSort.NAME, ListTypeFilter.ALL).isNotEmpty()
                    )
            }
        }
    })
