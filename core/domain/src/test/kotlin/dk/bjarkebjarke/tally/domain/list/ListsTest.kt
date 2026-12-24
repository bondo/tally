package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.time.Instant

// trace: M2-18 LIST-01.1 LIST-02.3 LIST-02.4 LIST-03.1 LIST-03.2
// trace: M2-21 VIS-02.1 VIS-02.3 VIS-04.1 LIST-04.1
// trace: M2-21.1 LIST-04.1
// trace: M2-225

private fun seeded(
    id: String,
    createdBy: String,
    sharedWith: String?,
    deleting: Boolean = false,
) = TallyList(id, ListKind.PLAIN, id, createdBy, sharedWith, Instant.EPOCH, Instant.EPOCH, 0, 0, deleting)

/** The lists repository's contract (M2-18, M2-21) on [FakeLists], which the screens' tests use for Firestore. */
class ListsTest :
    FunSpec({
        test("a list is read through the household it is shared with, but not by its creator") {
            val anns = seeded("l", createdBy = "ann", sharedWith = "home")
            anns.readThrough("bob") shouldBe "home"
            anns.readThrough("ann") shouldBe null
            anns.copy(sharedWith = null).readThrough("bob") shouldBe null
            anns.copy(createdBy = null).readThrough("bob") shouldBe "home"
        }

        test("create stores a private list with counts 0 under a new id, the name trimmed") {
            val lists = FakeLists("me")
            val made = lists.create(ListKind.COLLECTION, "  Films  ") as ListCreation.Created
            val stored =
                lists
                    .overview()
                    .first()!!
                    .lists
                    .single()
            stored.id shouldBe made.id
            stored.name shouldBe "Films"
            stored.kind shouldBe ListKind.COLLECTION
            stored.createdBy shouldBe "me"
            stored.sharedWith shouldBe null
            stored.itemCount shouldBe 0
            stored.haveCount shouldBe 0
        }

        test("two creates get two ids") {
            runTest {
                val lists = FakeLists("me")
                val a = lists.create(ListKind.PLAIN, "A") as ListCreation.Created
                val b = lists.create(ListKind.PLAIN, "A") as ListCreation.Created
                (a.id == b.id) shouldBe false
            }
        }

        test("a blank or too long name creates nothing") {
            runTest {
                val lists = FakeLists("me")
                lists.create(ListKind.PLAIN, "   ") shouldBe ListCreation.InvalidName(NameError.Empty)
                lists.create(ListKind.PLAIN, "a".repeat(81)) shouldBe ListCreation.InvalidName(NameError.TooLong)
                lists.overview().first()!!.lists shouldBe emptyList()
            }
        }

        test("rename changes the name and updatedAt only") {
            runTest {
                val lists = FakeLists("me")
                val id = (lists.create(ListKind.PLAIN, "Old") as ListCreation.Created).id
                val before =
                    lists
                        .overview()
                        .first()!!
                        .lists
                        .single()
                lists.rename(id, " New ") shouldBe ListRename.Renamed
                val after =
                    lists
                        .overview()
                        .first()!!
                        .lists
                        .single()
                after shouldBe before.copy(name = "New", updatedAt = after.updatedAt)
                (after.updatedAt > before.updatedAt) shouldBe true
            }
        }

        test("rename with an invalid name or of an unknown list changes nothing") {
            runTest {
                val lists = FakeLists("me")
                val id = (lists.create(ListKind.PLAIN, "Old") as ListCreation.Created).id
                lists.rename(id, "") shouldBe ListRename.InvalidName(NameError.Empty)
                lists.rename("nope", "X") shouldBe ListRename.Failed
                lists
                    .overview()
                    .first()!!
                    .lists
                    .single()
                    .name shouldBe "Old"
            }
        }

        test("rename of a list the user cannot see (deleting, or another household's) is Failed and changes nothing") {
            runTest {
                val lists = FakeLists("me", householdId = "h")
                lists.seed(seeded("d", "me", null, true))
                lists.seed(seeded("t", "you", "other"))
                lists.seed(seeded("p", "you", null))
                listOf("d", "t", "p").forEach { lists.rename(it, "X") shouldBe ListRename.Failed }
                lists.seed(seeded("s", "you", "h"))
                lists.rename("s", "X") shouldBe ListRename.Renamed
            }
        }

        test("the overview follows the household: shared lists show while in it and go when it is left") {
            runTest {
                val lists = FakeLists("me", householdId = "h")
                lists.seed(seeded("s", "you", "h"))
                lists.seed(seeded("t", "you", "other"))
                lists.seed(seeded("p", "you", null))
                lists
                    .overview()
                    .first()!!
                    .lists
                    .map { it.id } shouldBe listOf("s")
                lists.householdId = null
                lists.overview().first()!!.lists shouldBe emptyList()
            }
        }

        test("a list being deleted is not in the overview") {
            runTest {
                val lists = FakeLists("me")
                lists.seed(seeded("d", "me", null, true))
                lists.overview().first()!!.lists shouldBe emptyList()
            }
        }

        test("a create or rename is an unsent change until the server answers") {
            runTest {
                val lists = FakeLists("me")
                lists.create(ListKind.PLAIN, "A")
                lists.unsent.seen shouldBe true
                lists.acknowledge()
                lists.unsent.seen shouldBe false
            }
        }

        test("any valid name round-trips trimmed") {
            checkAll(Arb.string(1..30)) { raw ->
                runTest {
                    val lists = FakeLists("me")
                    if (ListValidation.listName(raw) == null) {
                        lists.create(ListKind.PLAIN, raw)
                        lists
                            .overview()
                            .first()!!
                            .lists
                            .single()
                            .name shouldBe Validation.normalizedName(raw)
                    }
                }
            }
        }
        test("share sets sharedWith of an own private list to the household, and stop sharing sets it back") {
            runTest {
                val lists = FakeLists("me")
                lists.seed(seeded("a", "me", null))
                lists.share("a") shouldBe ListSharing.NoHousehold // in no household: nothing written
                lists.householdId = "h"
                lists.share("a") shouldBe ListSharing.Done
                lists.all.single().sharedWith shouldBe "h"
                (lists.all.single().updatedAt > Instant.EPOCH) shouldBe true
                lists.share("a") shouldBe ListSharing.Failed // shared already
                lists.stopSharing("a") shouldBe ListSharing.Done
                lists.all.single().sharedWith shouldBe null
                lists.stopSharing("a") shouldBe ListSharing.Failed // private already
            }
        }

        test("share and stop sharing of a list that is not the caller's own, or being deleted, change nothing") {
            runTest {
                val lists = FakeLists("me", householdId = "h")
                val others = listOf(seeded("s", "you", "h"), seeded("p", "you", null), seeded("d", "me", null, true))
                others.forEach(lists::seed)
                listOf("s", "p", "d", "nope").forEach {
                    lists.share(it) shouldBe ListSharing.Failed
                    lists.stopSharing(it) shouldBe ListSharing.Failed
                }
                lists.householdId = null
                lists.share("p") shouldBe ListSharing.Failed // the list is checked before the household
                lists.all shouldBe others
            }
        }

        test("delete removes a visible list, also one shared with the household; an unknown or hidden one fails") {
            runTest {
                val lists = FakeLists("me", householdId = "h")
                lists.seed(seeded("a", "me", null))
                lists.seed(seeded("s", "you", "h"))
                lists.seed(seeded("t", "you", "other"))
                lists.delete("a") shouldBe ListDeletion.Deleted
                lists.delete("s") shouldBe ListDeletion.Deleted
                listOf("t", "a", "nope").forEach { lists.delete(it) shouldBe ListDeletion.Failed }
                lists.all.map { it.id } shouldBe listOf("t")
            }
        }

        test("finishDeletes finishes the flagged lists of both start queries, each once, and nothing else") {
            runTest {
                val lists = FakeLists("me", householdId = "h")
                val kept = listOf(seeded("a", "me", null), seeded("s", "you", "h"), seeded("t", "you", "other", true))
                kept.forEach(lists::seed)
                listOf(seeded("d", "me", null, true), seeded("e", "me", "h", true), seeded("f", "you", "h", true))
                    .forEach(lists::seed)
                val deleted = listOf("d", "e", "f").associateWith { ListDeletion.Deleted }
                lists.finishDeletes() shouldBe FinishedDeletes(deleted, answered = true)
                lists.all shouldBe kept
                lists.finishDeletes() shouldBe FinishedDeletes(emptyMap(), answered = true)
            }
        }

        test(
            "finishDeletes removes exactly the flagged lists its queries return, also in no household, over any lists",
        ) {
            val anyList =
                arbitrary {
                    val sharedWith = Arb.element("h", "other").orNull().bind()
                    seeded("l${it.random.nextInt()}", Arb.element("me", "you").bind(), sharedWith, Arb.boolean().bind())
                }
            checkAll(Arb.list(anyList, 0..8), Arb.element("h", "other").orNull()) { seeds, household ->
                runTest {
                    val lists = FakeLists("me", householdId = household)
                    val unique = seeds.distinctBy { it.id }
                    unique.forEach(lists::seed)
                    val finished =
                        unique.filter {
                            it.deleting && (it.createdBy == "me" || (household != null && it.sharedWith == household))
                        }
                    lists.finishDeletes().lists shouldBe finished.associate { it.id to ListDeletion.Deleted }
                    lists.all shouldBe unique - finished.toSet()
                }
            }
        }

        // trace: M2-173
        test("a run of finishDeletes is complete when the server answered and no pass stopped in the middle") {
            val ends = listOf(ListDeletion.Deleted, ListDeletion.Failed, ListDeletion.ReadOnly)
            for (answered in listOf(true, false)) {
                FinishedDeletes(emptyMap(), answered).complete shouldBe answered
                FinishedDeletes(ends.associateBy { "$it" }, answered).complete shouldBe answered
                FinishedDeletes((ends + ListDeletion.Left).associateBy { "$it" }, answered).complete shouldBe false
                FinishedDeletes(mapOf("a" to ListDeletion.Left), answered).complete shouldBe false
            }
        }

        // trace: M2-80.1 LIST-01.8
        test("a list with a newer schemaVersion refuses rename, share, stop sharing and delete, one each, unchanged") {
            runTest {
                val newer = seeded("n", "me", null).copy(schemaVersion = ListSchema.KNOWN_VERSION + 1L)
                val lists = FakeLists("me", householdId = "h")
                lists.seed(newer)
                lists.rename("n", "New name") shouldBe ListRename.ReadOnly
                lists.share("n") shouldBe ListSharing.ReadOnly
                lists.stopSharing("n") shouldBe ListSharing.ReadOnly
                lists.delete("n") shouldBe ListDeletion.ReadOnly
                lists.all shouldBe listOf(newer)
                lists.unsent.seen shouldBe false
            }
        }

        // trace: M2-80.1 LIST-01.8
        test("a list at the known, an older or no schemaVersion keeps every write, none is refused") {
            for (version in listOf(ListSchema.KNOWN_VERSION.toLong(), ListSchema.KNOWN_VERSION - 1L, null)) {
                runTest {
                    val lists = FakeLists("me", householdId = "h")
                    lists.seed(seeded("a", "me", null).copy(schemaVersion = version))
                    lists.rename("a", "Other") shouldBe ListRename.Renamed
                    lists.share("a") shouldBe ListSharing.Done
                    lists.stopSharing("a") shouldBe ListSharing.Done
                    lists.delete("a") shouldBe ListDeletion.Deleted
                }
            }
        }

        // trace: M2-269.1 LIST-01.9 LIST-01.11
        test("the fake's failed query stays marked over new collections until the server answers one") {
            runTest {
                val lists = FakeLists("me", "h")
                lists.seed(seeded("a", "me", null))
                lists.householdUnreadable = true
                lists.overview().first()!!.partial shouldBe true
                lists.householdUnreadable = false
                lists.copyOnly = true
                lists.overview().first()!!.partial shouldBe true
                lists.copyOnly = false
                lists.overview().first()!!.partial shouldBe false
            }
        }
    })
