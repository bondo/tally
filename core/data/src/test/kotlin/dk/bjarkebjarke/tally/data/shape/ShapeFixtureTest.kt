package dk.bjarkebjarke.tally.data.shape

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant

// trace: M2-76
class ShapeFixtureTest {
    private val catalog =
        listOf(
            WriteShape(
                "list.create",
                Method.Set,
                "lists/{listId}",
                "creator",
                null,
                mapOf("name" to "n", "itemCount" to 1, "createdAt" to Sentinel.ServerTimestamp, "open" to true),
            ),
            WriteShape(
                "item.tick",
                Method.Update,
                "lists/{listId}/items/{itemId}",
                "member",
                "item.tick",
                mapOf(
                    "have" to true,
                    "updatedBy" to "u",
                    "haveCount" to Sentinel.Increment(1),
                    "year" to Sentinel.Delete,
                ),
            ),
            WriteShape("item.delete", Method.Delete, "lists/{listId}/items/{itemId}", "member", "item.delete"),
            WriteShape(
                "user.create",
                Method.SetMerge,
                "users/{uid}",
                "self",
                null,
                mapOf(
                    "at" to Instant.EPOCH,
                    "x" to null,
                ),
            ),
        )

    private val one = ShapeFixture.render("compat-1", catalog)

    private fun changed(
        id: String,
        change: (WriteShape) -> WriteShape,
    ) = catalog.map { if (it.id == id) change(it) else it }

    private fun diff(actual: List<WriteShape>) = ShapeFixture.parse(one).differences(actual)

    @Test
    fun `a fixture rendered from the catalog reads back as the same shapes`() {
        val fixture = ShapeFixture.parse(one)
        fixture.name shouldBe "compat-1"
        fixture.differences(catalog).shouldBeEmpty()
        fixture.writes.getValue("item.tick").fields shouldBe
            mapOf("have" to "bool", "updatedBy" to "string", "haveCount" to "increment", "year" to "delete")
    }

    @Test
    fun `types name every kind of value`() {
        typeOf(null) shouldBe "null"
        typeOf("s") shouldBe "string"
        typeOf(true) shouldBe "bool"
        typeOf(1) shouldBe "int"
        typeOf(1L) shouldBe "int"
        typeOf(Instant.EPOCH) shouldBe "timestamp"
        typeOf(Sentinel.ServerTimestamp) shouldBe "serverTimestamp"
        typeOf(Sentinel.Increment(2)) shouldBe "increment"
        typeOf(Sentinel.Delete) shouldBe "delete"
        typeOf(emptyMap<String, Any?>()) shouldBe "emptyMap"
    }

    @Test
    fun `a value with no shape type is an error`() {
        runCatching { typeOf(1.5) }.isFailure shouldBe true
        runCatching { typeOf(mapOf("a" to "G")) }.isFailure shouldBe true // its keys would go unseen
    }

    // trace: M3-15.3.1
    // An update()'s path has a dot instead (placed.{itemId}): it changes that place alone, a map here goes whole.
    @Test
    fun `a field inside a map is recorded under the map's name and its own, and every change of it is seen`() {
        fun entry(vararg after: Pair<String, Any?>) =
            WriteShape("e", Method.Set, "a/{b}", "self", null, mapOf("before" to null, "after" to mapOf(*after)))
        val was = entry("name" to "n", "createdAt" to Sentinel.ServerTimestamp)
        was.types() shouldBe
            mapOf("before" to "null", "after/name" to "string", "after/createdAt" to "serverTimestamp")
        val fixture = ShapeFixture.parse(ShapeFixture.render("compat-1", listOf(was)))
        fixture.differences(listOf(was)).shouldBeEmpty()
        fixture.differences(listOf(entry("name" to "n", "createdAt" to Instant.EPOCH))) shouldBe
            listOf("write e: field after/createdAt type serverTimestamp -> timestamp")
        fixture.differences(listOf(entry("createdAt" to Sentinel.ServerTimestamp, "have" to true))) shouldBe
            listOf(
                "write e: field after/name dropped (or renamed)",
                "write e: field after/have is new (or renamed)",
            )
        entry().types() shouldBe mapOf("before" to "null", "after" to "emptyMap")
        runCatching { entry("a" to mapOf("b" to 1)).types() }.isFailure shouldBe true // a map in a map has no form
        for (method in listOf(Method.SetMerge, Method.Update)) {
            runCatching { was.copy(method = method).types() }.isFailure shouldBe true // only a set() is one we send
        }
    }

    @Test
    fun `the render is in name order, inline when it fits and one a line when it does not`() {
        one shouldContain "\"fields\": { \"at\": \"timestamp\", \"x\": \"null\" }"
        one shouldContain "\"fields\": {}"
        val wide =
            WriteShape("w", Method.Set, "a/{b}", "self", null, (1..8).associate { "someLongFieldName$it" to "x" })
        ShapeFixture.render("compat-2", listOf(wide)) shouldContain
            "\"fields\": {\n        \"someLongFieldName1\": \"string\","
        one.lines().all { it.length <= 100 } shouldBe true
        one.endsWith("}\n") shouldBe true
    }

    @Test
    fun `a renamed field fails, naming the write and the field`() {
        val lines = diff(changed("list.create") { it.copy(fields = it.fields - "name" + ("title" to "x")) })
        lines shouldContain "write list.create: field name dropped (or renamed)"
        lines shouldContain "write list.create: field title is new (or renamed)"
    }

    @Test
    fun `a dropped field fails, naming the write and the field`() {
        diff(changed("item.tick") { it.copy(fields = it.fields - "updatedBy") }) shouldBe
            listOf("write item.tick: field updatedBy dropped (or renamed)")
    }

    @Test
    fun `a new field fails, naming the write and the field`() {
        diff(changed("list.create") { it.copy(fields = it.fields + ("color" to "red")) }) shouldBe
            listOf("write list.create: field color is new (or renamed)")
    }

    @Test
    fun `a changed type fails, naming the write, the field and both types`() {
        diff(changed("list.create") { it.copy(fields = it.fields + ("itemCount" to "0")) }) shouldBe
            listOf("write list.create: field itemCount type int -> string")
    }

    @Test
    fun `a changed sentinel fails`() {
        diff(changed("item.tick") { it.copy(fields = it.fields + ("haveCount" to Sentinel.ServerTimestamp)) }) shouldBe
            listOf("write item.tick: field haveCount type increment -> serverTimestamp")
    }

    @Test
    fun `a changed method, path, actor or batch fails`() {
        val lines =
            diff(
                changed("item.tick") {
                    it.copy(method = Method.Set, path = "lists/{id}", actor = "owner", batch = null)
                },
            )
        lines shouldBe
            listOf(
                "write item.tick: method update -> set",
                "write item.tick: path lists/{listId}/items/{itemId} -> lists/{id}",
                "write item.tick: actor member -> owner",
                "write item.tick: batch item.tick -> null",
            )
    }

    @Test
    fun `a write added or removed fails`() {
        diff(catalog + WriteShape("x.new", Method.Delete, "x/{id}", "self", null)) shouldBe
            listOf("write x.new: sent now, not in compat-1")
        diff(catalog.drop(1)) shouldBe listOf("write list.create: in compat-1, not sent any more")
    }

    @Test
    fun `the newest fixture is the highest number, not the last name`(
        @TempDir dir: File,
    ) {
        File(dir, "compat-2.json").writeText(ShapeFixture.render("compat-2", catalog))
        File(dir, "compat-10.json").writeText(ShapeFixture.render("compat-10", catalog.drop(1)))
        File(dir, "compat-x.json").writeText("not a fixture")
        ShapeFixture.newest(dir).name shouldBe "compat-10"
    }

    @Test
    fun `no fixture in the folder is an error`(
        @TempDir dir: File,
    ) {
        runCatching { ShapeFixture.newest(dir) }.isFailure shouldBe true
    }

    @Test
    fun `a new fixture makes the change pass and leaves compat-1 as it was`(
        @TempDir dir: File,
    ) {
        File(dir, "compat-1.json").writeText(one)
        val after = changed("list.create") { it.copy(fields = it.fields + ("color" to "red")) }
        ShapeFixture.newest(dir).differences(after) shouldNotBe emptyList<String>()
        File(dir, "compat-2.json").writeText(ShapeFixture.render("compat-2", after))
        ShapeFixture.newest(dir).name shouldBe "compat-2"
        ShapeFixture.newest(dir).differences(after).shouldBeEmpty()
        File(dir, "compat-1.json").readText() shouldBe one
    }

    @Test
    fun `an inline fields line of exactly 100 columns stays inline, 101 goes one a line`() {
        fun fieldsLine(keyLength: Int): String =
            ShapeFixture
                .render(
                    "c",
                    listOf(
                        WriteShape(
                            "w",
                            Method.Set,
                            "a/{b}",
                            "self",
                            null,
                            mapOf("k".repeat(keyLength) to "x"),
                        ),
                    ),
                ).lines()
                .first { it.contains("\"fields\"") }
        fieldsLine(68).length shouldBe 100
        fieldsLine(68) shouldContain "{ \""
        fieldsLine(69) shouldBe "      \"fields\": {"
    }

    @Test
    fun `two catalog writes with the same id are an error naming the id`() {
        val twin = catalog.first().copy(fields = mapOf("other" to "x"))
        val message = runCatching { diff(catalog + twin) }.exceptionOrNull()?.message
        message shouldContain "duplicate write id list.create"
    }

    @Test
    fun `a fixture with the same id twice is an error naming the id`() {
        val twin = catalog.first().copy(fields = mapOf("other" to "x"))
        val message =
            runCatching {
                ShapeFixture.parse(ShapeFixture.render("compat-1", catalog + twin))
            }.exceptionOrNull()?.message
        message shouldContain "duplicate write id list.create"
    }
}
