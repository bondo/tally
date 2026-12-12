package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.set
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-25 HH-05.3

private val uids = Arb.element("ann", "bob", "cat", "dan")

private val lists: Arb<TallyList> =
    Arb.bind(uids.orNull(0.1), Arb.element("home", null)) { creator, household ->
        TallyList("l", ListKind.PLAIN, "Films", creator, household, Instant.EPOCH, Instant.EPOCH, 0, 0)
    }

private fun item(
    id: String,
    createdBy: String?,
    updatedBy: String?,
) = ListItem(id, "Dune", false, null, null, createdBy, Instant.EPOCH, Instant.EPOCH, updatedBy)

/** Items with distinct ids in order: "0", "1", ... */
private val itemLists: Arb<List<ListItem>> =
    Arb.list(Arb.bind(uids.orNull(0.2), uids.orNull(0.2)) { c, u -> c to u }, 0..10).map { pairs ->
        pairs.mapIndexed { i, (c, u) -> item("$i", c, u) }
    }

/** [items] after every update of [pages] landed. */
private fun applied(
    items: List<ListItem>,
    pages: List<List<Anonymise>>,
): List<ListItem> {
    val byId = pages.flatten().associateBy { it.itemId }
    return items.map { item ->
        val update = byId[item.id] ?: return@map item
        item.copy(
            createdBy = item.createdBy.takeUnless { update.createdBy },
            updatedBy = item.updatedBy.takeUnless { update.updatedBy },
        )
    }
}

class FormerMembersTest :
    FunSpec({
        val home = TallyList("l", ListKind.PLAIN, "Films", "ann", "home", Instant.EPOCH, Instant.EPOCH, 0, 0)

        test("a uid is former when set, not the creator's and not current") {
            FormerMembers.isFormer("bob", home, setOf("ann", "cat")) shouldBe true
            FormerMembers.isFormer("cat", home, setOf("ann", "cat")) shouldBe false
            FormerMembers.isFormer("ann", home, emptySet()) shouldBe false // the creator, a member or not
            FormerMembers.isFormer(null, home, emptySet()) shouldBe false
        }

        test("a removed member's and a leaver's uids go, a current member's and the creator's stay") {
            val items =
                listOf(
                    item("a", "ann", "ann"),
                    item("b", "bob", "dan"), // Bob removed, Dan still a member: only createdBy
                    item("c", "dan", "cat"), // Cat left: only updatedBy
                    item("d", "dan", "dan"),
                    item("e", null, "bob"),
                )
            FormerMembers.pages(home, setOf("ann", "dan"), items) shouldBe
                listOf(
                    listOf(Anonymise("b", true, false), Anonymise("c", false, true), Anonymise("e", false, true)),
                )
        }

        test("on a list no longer shared every uid but the creator's and the caller's goes, in pages of 3") {
            val private = home.copy(sharedWith = null)
            val items = listOf("bob", "cat", "dan", "ann", "bob").mapIndexed { i, uid -> item("$i", uid, uid) }
            FormerMembers.pages(private, setOf("ann"), items) shouldBe
                listOf(
                    listOf(Anonymise("0", true, true), Anonymise("1", true, true), Anonymise("2", true, true)),
                    listOf(Anonymise("4", true, true)),
                )
        }

        // Property (M2.md L6, PLAN 3.1 Items): the pages null exactly the former uids, each item at most once and in
        // the items' order, never a current member's or the creator's, in full pages of 3 but the last; once they
        // landed nothing is left to null.
        test("the pages null exactly the former uids, in order and in pages of 3, and leave nothing to null") {
            checkAll(lists, Arb.set(uids, 0..4), itemLists) { list, current, items ->
                val pages = FormerMembers.pages(list, current, items)
                val updates = pages.flatten()
                pages.all { it.size in 1..FormerMembers.PAGE } shouldBe true
                pages.dropLast(1).all { it.size == FormerMembers.PAGE } shouldBe true
                updates.map { it.itemId } shouldBe
                    items
                        .filter {
                            FormerMembers.isFormer(it.createdBy, list, current) ||
                                FormerMembers.isFormer(it.updatedBy, list, current)
                        }.map { it.id }
                val byId = items.associateBy { it.id }
                updates.forEach { update ->
                    val item = checkNotNull(byId[update.itemId])
                    update.createdBy shouldBe FormerMembers.isFormer(item.createdBy, list, current)
                    update.updatedBy shouldBe FormerMembers.isFormer(item.updatedBy, list, current)
                }
                val after = applied(items, pages)
                after.all { it.createdBy == null || it.createdBy == list.createdBy || it.createdBy in current } shouldBe
                    true
                after.all { it.updatedBy == null || it.updatedBy == list.createdBy || it.updatedBy in current } shouldBe
                    true
                FormerMembers.pages(list, current, after) shouldBe emptyList()
            }
        }

        test("isFormer is exactly: set, not the creator's, not current") {
            checkAll(uids.orNull(0.2), lists, Arb.set(uids, 0..4)) { uid, list, current ->
                FormerMembers.isFormer(uid, list, current) shouldBe
                    (uid != null && uid != list.createdBy && uid !in current)
            }
        }
    })
