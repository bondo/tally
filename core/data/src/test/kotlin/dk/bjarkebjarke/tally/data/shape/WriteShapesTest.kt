package dk.bjarkebjarke.tally.data.shape

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// trace: M2-76
class WriteShapesTest {
    private val fixtures = File("../../firebase/test/compat")

    private fun changed(
        id: String,
        change: (WriteShape) -> WriteShape,
    ) = WriteShapes.all.map { if (it.id == id) change(it) else it }

    @Test
    fun `the app's current write shapes equal the newest fixture`() {
        ShapeFixture.newest(fixtures).differences(WriteShapes.all).shouldBeEmpty()
    }

    @Test
    fun `the catalog regenerates the newest fixture byte for byte`() {
        val newest = ShapeFixture.newest(fixtures).name
        ShapeFixture.render(newest, WriteShapes.all) shouldBe File(fixtures, "$newest.json").readText()
    }

    // trace: M2-197.1.2
    @Test
    fun `compat-2 adds the pin and the unpin to compat-1 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val one = writes("compat-1")
        val two = writes("compat-2")
        two.filterKeys { it in one } shouldBe one
        (two.keys - one.keys) shouldBe setOf("user.pin", "user.unpin")
        WriteShapes.all.filter { it.id.endsWith("pin") }.map { it.method to it.types() } shouldBe
            listOf(
                Method.Update to mapOf("pinned" to "arrayUnion"),
                Method.Update to mapOf("pinned" to "arrayRemove"),
            )
    }

    // trace: M2-199.1.2.1
    @Test
    fun `compat-3 adds the archive and the bring back to compat-2 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val two = writes("compat-2")
        val three = writes("compat-3")
        three.filterKeys { it in two } shouldBe two
        (three.keys - two.keys) shouldBe setOf("user.archive", "user.unarchive")
        WriteShapes.all.filter { it.id.endsWith("archive") }.map { it.method to it.types() } shouldBe
            listOf(
                Method.Update to mapOf("archived" to "arrayUnion", "pinned" to "arrayRemove"),
                Method.Update to mapOf("archived" to "arrayRemove", "pinned" to "arrayRemove"),
            )
    }

    // trace: M2-270.6
    @Test
    fun `compat-4 adds the start, the sort and the moves of My order to compat-3 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val three = writes("compat-3")
        val four = writes("compat-4")
        four.filterKeys { it in three } shouldBe three
        val order = "lists/{listId}/order/hand"
        val sort = mapOf("sort" to "string", "updatedAt" to "serverTimestamp")
        val start = mapOf("start" to "string", "startedAt" to "serverTimestamp", "placed" to "emptyMap")

        fun move(vararg places: Pair<String, String>) = Recorded("update", order, "member", null, mapOf(*places))
        val (one, other) = "placed.{itemId}" to "placed.{otherItemId}"
        (four - three.keys) shouldBe
            mapOf(
                "order.start" to Recorded("set", order, "member", "order.start", start),
                "order.start.list" to Recorded("update", "lists/{listId}", "member", "order.start", sort),
                "list.sort" to Recorded("update", "lists/{listId}", "member", null, sort),
                "order.move" to move(one to "string"),
                "order.move.several" to move(one to "string", other to "string"),
                "order.move.takeOut" to move(one to "string", other to "delete"),
                "order.move.back" to move(one to "delete"),
            )
    }

    // trace: M2-270.7
    @Test
    fun `compat-5 takes the order along in the batch that deletes the list and changes nothing else of compat-4`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val four = writes("compat-4")
        val five = writes("compat-5")
        val list = "lists/{listId}"
        four.getValue("list.delete") shouldBe Recorded("delete", list, "creator", null, emptyMap())
        five.filterValues { it !in four.values } shouldBe
            mapOf(
                "list.delete" to Recorded("delete", list, "creator", "list.delete", emptyMap()),
                "list.delete.order" to Recorded("delete", "$list/order/hand", "creator", "list.delete", emptyMap()),
            )
        (five - setOf("list.delete", "list.delete.order")) shouldBe four - "list.delete"
    }

    // trace: M2-347
    @Test
    fun `compat-6 empties createdBy in the hand-over of compat-5 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val five = writes("compat-5")
        val six = writes("compat-6")
        val id = "household.transfer.household"
        (six - id) shouldBe (five - id)
        six.getValue(id) shouldBe
            Recorded(
                "update",
                "households/{householdId}",
                "owner",
                "household.transfer",
                mapOf("createdBy" to "null", "ownerUid" to "string"),
            )
    }

    // trace: M3-12
    @Test
    fun `compat-7 adds the share of a list with a history to compat-6 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val six = writes("compat-6")
        val seven = writes("compat-7")
        seven.filterKeys { it in six } shouldBe six
        val now = "serverTimestamp"
        val fields =
            mapOf("sharedWith" to "string", "historyFrom" to now, "historyPrivate" to "bool", "updatedAt" to now)
        (seven - six.keys) shouldBe
            mapOf("list.share.history" to Recorded("update", "lists/{listId}", "creator", null, fields))
    }

    // trace: M3-12.1
    @Test
    fun `compat-8 adds the deletes of the history of a list to compat-7 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val seven = writes("compat-7")
        val eight = writes("compat-8")
        eight.filterKeys { it in seven } shouldBe seven
        val list = "lists/{listId}"
        val log = "$list/history/{logId}"
        val cleared = mapOf("historyCleared" to "bool", "updatedAt" to "serverTimestamp")

        fun deleted(path: String) = Recorded("delete", path, "creator", "list.delete.history", emptyMap())
        (eight - seven.keys) shouldBe
            mapOf(
                "list.delete.entry" to deleted("$log/changes/{entryId}"),
                "list.delete.log" to deleted(log),
                "list.clearHistory" to Recorded("update", list, "creator", null, cleared),
            )
    }

    // trace: M3-15.3
    // trace: M3-15
    @Test
    fun `compat-9 adds a history's start, a log and each entry with its change to compat-8 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val eight = writes("compat-8")
        val nine = writes("compat-9")
        nine.filterKeys { it in eight } shouldBe eight
        val new = nine - eight.keys
        val name = mapOf("name" to "string")
        val years = mapOf("releaseYear" to "int", "reReleaseYear" to "int")
        val have = mapOf("have" to "bool")
        val made = name + years + have + ("createdAt" to NOW)
        val stored = made + ("createdAt" to "timestamp")
        val mine = mapOf("mine" to "bool")
        val undoes = mapOf("undoes" to "string")
        val redoes = mapOf("redoes" to "string")
        val step = mapOf("step" to "string")
        new shouldBe
            mapOf(
                "history.start" to
                    Recorded("update", LIST, "member", null, mapOf("historyFrom" to NOW, "updatedAt" to NOW)),
                "history.log" to Recorded("set", LOG, "member", null, mapOf("uid" to "string", "since" to NOW)),
                item("add.item", "set", made + ("createdBy" to "string")),
                counts("add", "itemCount"),
                entry("add.entry", null, made),
                item("restore.item", "set", stored + ("createdBy" to "null")),
                item("restore.item.mine", "set", stored + ("createdBy" to "string")),
                counts("restore", "itemCount", "haveCount"),
                entry("restore.entry", null, stored, undoes),
                entry("restore.entry.mine", null, stored, undoes),
                item("edit.item", "update", name + years),
                entry("edit.entry", name + years, name + years),
                item("clearYear.item", "update", name + years.mapValues { "delete" }),
                entry("clearYear.entry", name + years, name),
                item("tick.item", "update", have),
                counts("tick", "haveCount"),
                entry("tick.entry", have, have, name),
                item("remove.item", "delete", null),
                counts("remove", "itemCount", "haveCount"),
                entry("remove.entry", stored, null),
                entry("remove.entry.mine", made, null, mine, base = "null"),
                item("undo.item", "update", name),
                entry("undo.entry", name, name, undoes),
                entry("undo.entry.step", name, name, undoes + step),
                item("redo.item", "update", name),
                entry("redo.entry", name, name, redoes),
                entry("redo.entry.step", name, name, redoes + step),
            )
    }

    // trace: M3-13.2
    @Test
    fun `compat-10 adds the close of one's own log to compat-9 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val nine = writes("compat-9")
        val ten = writes("compat-10")
        ten.filterKeys { it in nine } shouldBe nine
        (ten - nine.keys) shouldBe
            mapOf(
                "history.close.account" to
                    Recorded("update", LOG, "member", null, mapOf("uid" to "null", "until" to NOW)),
            )
    }

    // trace: M3-13.4
    @Test
    fun `compat-11 adds the close of another person's log to compat-10 and changes nothing else`() {
        fun writes(set: String) = ShapeFixture.parse(File(fixtures, "$set.json").readText()).writes
        val ten = writes("compat-10")
        val eleven = writes("compat-11")
        eleven.filterKeys { it in ten } shouldBe ten
        (eleven - ten.keys) shouldBe
            mapOf(
                "history.close.former" to
                    Recorded("update", LOG, "member", null, mapOf("uid" to "null", "until" to NOW)),
            )
    }

    @Test
    fun `a rendered fixture reads back as the same shapes, and TALLY_WRITE_FIXTURE=compat-N writes the next one`() {
        ShapeFixture
            .parse(
                ShapeFixture.render("compat-12", WriteShapes.all),
            ).differences(WriteShapes.all)
            .shouldBeEmpty()
        System.getenv("TALLY_WRITE_FIXTURE")?.let {
            File(fixtures, "$it.json").writeText(ShapeFixture.render(it, WriteShapes.all))
        }
    }

    @Test
    fun `a renamed field fails, naming the write and the field`() {
        val renamed =
            changed("user.rename") { it.copy(fields = it.fields - "name" + ("title" to "x")) }
        val lines = ShapeFixture.newest(fixtures).differences(renamed)
        lines shouldContain "write user.rename: field name dropped (or renamed)"
        lines shouldContain "write user.rename: field title is new (or renamed)"
    }

    @Test
    fun `a dropped field fails, naming the write and the field`() {
        val dropped = changed("household.create.member") { it.copy(fields = it.fields - "joinedAt") }
        ShapeFixture.newest(fixtures).differences(dropped) shouldBe
            listOf("write household.create.member: field joinedAt dropped (or renamed)")
    }

    @Test
    fun `a new field fails, naming the write and the field`() {
        val added = changed("household.create") { it.copy(fields = it.fields + ("color" to "red")) }
        ShapeFixture.newest(fixtures).differences(added) shouldBe
            listOf("write household.create: field color is new (or renamed)")
    }

    @Test
    fun `a changed type fails, naming the write, the field and both types`() {
        val retyped = changed("household.create") { it.copy(fields = it.fields + ("deleted" to "no")) }
        ShapeFixture.newest(fixtures).differences(retyped) shouldBe
            listOf("write household.create: field deleted type bool -> string")
    }

    @Test
    fun `a changed sentinel, method, path, actor or batch fails`() {
        val lines =
            ShapeFixture.newest(fixtures).differences(
                changed("household.create") {
                    it.copy(
                        fields = it.fields + ("name" to Sentinel.ServerTimestamp),
                        method = Method.Update,
                        path = "lists/{id}",
                        actor = "owner",
                        batch = null,
                    )
                },
            )
        lines.size shouldBe 5
    }

    @Test
    fun `a write added or removed fails`() {
        val extra = WriteShapes.all + WriteShape("x.new", Method.Delete, "x/{id}", "self", null)
        ShapeFixture.newest(fixtures).differences(extra) shouldBe listOf("write x.new: sent now, not in compat-11")
        ShapeFixture.newest(fixtures).differences(WriteShapes.all.drop(1)) shouldBe
            listOf("write ${WriteShapes.all.first().id}: in compat-11, not sent any more")
    }

    @Test
    fun `a new fixture makes the change pass and leaves the old one as it was`(
        @TempDir dir: File,
    ) {
        val one = File(fixtures, "compat-11.json").readText()
        File(dir, "compat-11.json").writeText(one)
        val after = changed("household.create") { it.copy(fields = it.fields + ("color" to "red")) }
        ShapeFixture.newest(dir).differences(after) shouldNotBe emptyList<String>()
        File(dir, "compat-12.json").writeText(ShapeFixture.render("compat-12", after))
        ShapeFixture.newest(dir).name shouldBe "compat-12"
        ShapeFixture.newest(dir).differences(after).shouldBeEmpty()
        File(dir, "compat-11.json").readText() shouldBe one
    }

    @Test
    fun `a fixture holds placeholders, no uid and no email`() {
        val text = File(fixtures, "compat-11.json").readText()
        text.contains("@") shouldBe false
        Regex("[A-Za-z0-9]{20,}").containsMatchIn(text.replace(Regex("\"[a-zA-Z.]+\""), "")) shouldBe false
        ShapeFixture.parse(text).writes.values.forEach { w ->
            w.path.split("/").forEach { part -> (part.startsWith("{") || part.matches(Regex("[a-z]+"))) shouldBe true }
        }
    }

    /** A write of an item, with who and when it was last changed, in the batch that its id names. */
    private fun item(
        id: String,
        method: String,
        fields: Map<String, String>?,
    ) = inBatch(id, method, "$LIST/items/{itemId}", fields?.plus(mapOf("updatedAt" to NOW, "updatedBy" to "string")))

    private fun counts(
        batch: String,
        vararg counts: String,
    ) = inBatch(
        "$batch.list",
        "update",
        LIST,
        counts.associateWith { "increment" } + mapOf("countedItem" to "string", "updatedAt" to NOW),
    )

    /** An entry: its two maps, null as in an add or a removal, and its [own] fields beside those of every entry. */
    private fun entry(
        id: String,
        before: Map<String, String>?,
        after: Map<String, String>?,
        own: Map<String, String> = emptyMap(),
        base: String = "timestamp",
    ): Pair<String, Recorded> {
        fun map(
            key: String,
            held: Map<String, String>?,
        ) = held?.mapKeys { "$key/${it.key}" } ?: mapOf(key to "null")
        val all = mapOf("item" to "string", "at" to NOW, "base" to base)
        return inBatch(id, "set", "$LOG/changes/{entryId}", map("before", before) + map("after", after) + own + all)
    }

    private fun inBatch(
        id: String,
        method: String,
        path: String,
        fields: Map<String, String>?,
    ) = "history.$id" to Recorded(method, path, "member", "history.${id.substringBefore(".")}", fields.orEmpty())

    private companion object {
        const val LIST = "lists/{listId}"
        const val LOG = "$LIST/history/{logId}"
        const val NOW = "serverTimestamp"
    }
}
