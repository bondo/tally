package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.time.Instant

// trace: M2-18 LIST-01.1 LIST-02.3 LIST-02.4 LIST-03.1 LIST-03.2

private fun seeded(
    id: String,
    createdBy: String,
    sharedWith: String?,
    deleting: Boolean = false,
) = TallyList(id, ListKind.PLAIN, id, createdBy, sharedWith, Instant.EPOCH, Instant.EPOCH, 0, 0, deleting)

/** The lists repository's contract (M2-18) on [FakeLists], which the screens' tests use in place of Firestore. */
class ListsTest :
    FunSpec({
        test("create stores a private list with counts 0 under a new id, the name trimmed") {
            val lists = FakeLists("me")
            val made = lists.create(ListKind.COLLECTION, "  Films  ") as ListCreation.Created
            val stored = lists.overview().first().single()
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
                lists.overview().first() shouldBe emptyList()
            }
        }

        test("rename changes the name and updatedAt only") {
            runTest {
                val lists = FakeLists("me")
                val id = (lists.create(ListKind.PLAIN, "Old") as ListCreation.Created).id
                val before = lists.overview().first().single()
                lists.rename(id, " New ") shouldBe ListRename.Renamed
                val after = lists.overview().first().single()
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
                    .first()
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
                lists.overview().first().map { it.id } shouldBe listOf("s")
                lists.householdId = null
                lists.overview().first() shouldBe emptyList()
            }
        }

        test("a list being deleted is not in the overview") {
            runTest {
                val lists = FakeLists("me")
                lists.seed(seeded("d", "me", null, true))
                lists.overview().first() shouldBe emptyList()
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
                            .first()
                            .single()
                            .name shouldBe Validation.normalizedName(raw)
                    }
                }
            }
        }
    })
