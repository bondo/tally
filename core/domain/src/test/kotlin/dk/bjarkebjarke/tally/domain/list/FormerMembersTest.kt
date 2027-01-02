package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-25 HH-05.3

private val uids = Arb.element("ann", "bob", "cat", "dan")

/** Sets of current uids, any size: Arb.set can fail when it must draw all four distinct values. */
private val currents: Arb<Set<String>> = Arb.list(uids, 0..4).map { it.toSet() }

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
            // the rules' formerUid (M2-13): on a private list any uid but the creator's; a list with no creator
            FormerMembers.isFormer("cat", home.copy(sharedWith = null), setOf("ann")) shouldBe true
            FormerMembers.isFormer("ann", home.copy(createdBy = null), setOf("bob")) shouldBe true
            // M2-13's rules test allows a page of 3 items with six former members' uids, not more (M2.md L10)
            FormerMembers.PAGE shouldBe 3
        }

        // Property (M2.md L6, PLAN 3.1 Items): the pages null exactly the former uids, each item at most once and in
        // the items' order, never a current member's or the creator's, in full pages of 3 but the last; once they
        // landed nothing is left to null.
        test("the pages null exactly the former uids, in order and in pages of 3, and leave nothing to null") {
            checkAll(lists, currents, itemLists) { list, current, items ->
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

        // trace: M2-377 LIST-01.8
        // Property: the pages and the members read of a list are as above up to the known version, and none past it.
        test("a list that is read-only for this version has no pages and needs no members") {
            val versions = Arb.element(null, 0L, ListSchema.KNOWN_VERSION.toLong(), ListSchema.KNOWN_VERSION + 1L, 99L)
            checkAll(lists, versions, currents, itemLists) { list, version, current, items ->
                val stored = list.copy(schemaVersion = version)
                val known = version == null || version <= ListSchema.KNOWN_VERSION
                FormerMembers.pages(stored, current, items) shouldBe
                    if (known) FormerMembers.pages(list, current, items) else emptyList()
                FormerMembers.needsMembers(stored, "cat", items) shouldBe
                    (known && FormerMembers.needsMembers(list, "cat", items))
            }
            val bobs = listOf(item("0", "bob", "bob"))
            val newer = home.copy(schemaVersion = ListSchema.KNOWN_VERSION + 1L)
            FormerMembers.pages(newer, setOf("ann"), bobs) shouldBe emptyList()
            FormerMembers.needsMembers(newer, "ann", bobs) shouldBe false
            val equal = home.copy(schemaVersion = ListSchema.KNOWN_VERSION.toLong())
            FormerMembers.pages(equal, setOf("ann"), bobs) shouldBe listOf(listOf(Anonymise("0", true, true)))
            FormerMembers.needsMembers(equal, "ann", bobs) shouldBe true
        }

        // Property (PLAN 3.3, M2-25.1's read cost): the members are read only when they can change the pages; when not,
        // the caller alone gives the same pages as any member set holding the caller.
        test("the members are needed exactly when a uid on a shared list is neither the creator's nor the caller's") {
            checkAll(lists, uids, currents, itemLists) { list, caller, members, items ->
                val alone = FormerMembers.pages(list, setOf(caller), items)
                FormerMembers.needsMembers(list, caller, items) shouldBe (list.sharedWith != null && alone.isNotEmpty())
                if (!FormerMembers.needsMembers(list, caller, items) && list.sharedWith != null) {
                    FormerMembers.pages(list, members + caller, items) shouldBe emptyList()
                }
            }
        }

        // trace: M3-13.1 ITEM-06.12
        // Property (M3.md H9, PLAN 3.3): on an editable list everyone's log is closed but the creator's and those of
        // the current set. The members are read for it exactly when a third person has a log of a shared list.
        test("the logs of former members are closed, and the members are needed only for those of a third person") {
            checkAll(lists, uids, currents, currents) { list, caller, current, writers ->
                FormerMembers.gone(list, current, writers + null) shouldBe
                    writers - current - setOfNotNull(list.createdBy)
                val others = FormerMembers.gone(list, setOf(caller), writers)
                val needed = FormerMembers.needsMembers(list, caller, emptyList(), writers + null)
                needed shouldBe (list.sharedWith != null && others.isNotEmpty())
                val newer = list.copy(schemaVersion = ListSchema.KNOWN_VERSION + 1L)
                FormerMembers.gone(newer, current, writers) shouldBe emptySet()
                FormerMembers.needsMembers(newer, caller, emptyList(), writers) shouldBe false
            }
        }
    })
