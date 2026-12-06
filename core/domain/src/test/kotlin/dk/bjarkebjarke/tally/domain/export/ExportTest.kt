package dk.bjarkebjarke.tally.domain.export

import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant

private val at = Instant.parse("2026-12-06T10:15:30Z")

// Hostile text: commas, quotes, line breaks, backslashes, control characters, non-BMP characters (emoji, math letters).
private val nasty = listOf(",", "\"", "\n", "\r\n", "\\", "\t", "\u0001", "🎬", "𝔸", "å", " ", "x")
private val text: Arb<String> =
    arbitrary { rs ->
        List(rs.random.nextInt(0, 8)) { nasty[rs.random.nextInt(nasty.size)] }.joinToString("")
    }

private val itemArb: Arb<ListItem> =
    arbitrary { rs ->
        ListItem(
            id = "iid-secret",
            name = text.bind(),
            have = Arb.boolean().bind(),
            releaseYear = Arb.int(1900..2100).orNull().bind(),
            reReleaseYear = Arb.int(1900..2100).orNull().bind(),
            createdBy = "uid-secret",
            createdAt = at,
            updatedAt = at,
            updatedBy = "uid-secret",
        )
    }

private val listArb: Arb<ExportedList> =
    arbitrary {
        ExportedList(
            TallyList(
                id = "lid-secret",
                kind = Arb.enum<ListKind>().bind(),
                name = text.bind(),
                createdBy = "uid-secret",
                sharedWith = if (Arb.boolean().bind()) "hid-secret" else null,
                createdAt = at,
                updatedAt = at,
                itemCount = 0,
                haveCount = 0,
            ),
            Arb.list(itemArb, 0..5).bind(),
        )
    }

private val listsArb = Arb.list(listArb, 0..4)

/** Minimal RFC 8259 reader, test only: proves the writer's output is valid JSON and round-trips. */
private class JsonReader(
    private val s: String,
) {
    private var i = 0

    fun parse(): Any? = value().also { check(i == s.length) { "trailing data at $i" } }

    private fun ws() {
        while (i < s.length && s[i] in " \n\r\t") i++
    }

    private fun value(): Any? {
        ws()
        return when (val c = s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> lit("true", true)
            'f' -> lit("false", false)
            'n' -> lit("null", null)
            else -> if (c == '-' || c.isDigit()) num() else error("bad char $c at $i")
        }
    }

    private fun lit(
        w: String,
        v: Any?,
    ): Any? {
        check(s.startsWith(w, i))
        i += w.length
        return v
    }

    private fun num(): Int {
        val st = i
        if (s[i] == '-') i++
        while (i < s.length && s[i].isDigit()) i++
        return s.substring(st, i).toInt()
    }

    private fun str(): String {
        i++
        val sb = StringBuilder()
        while (s[i] != '"') {
            val c = s[i++]
            check(c >= ' ') { "raw control char in string" }
            if (c != '\\') {
                sb.append(c)
            } else {
                when (val e = s[i++]) {
                    '"', '\\', '/' -> {
                        sb.append(e)
                    }

                    'n' -> {
                        sb.append('\n')
                    }

                    'r' -> {
                        sb.append('\r')
                    }

                    't' -> {
                        sb.append('\t')
                    }

                    'b' -> {
                        sb.append('\b')
                    }

                    'f' -> {
                        sb.append('\u000C')
                    }

                    'u' -> {
                        sb.append(s.substring(i, i + 4).toInt(16).toChar())
                        i += 4
                    }

                    else -> {
                        error("bad escape $e")
                    }
                }
            }
        }
        i++
        return sb.toString()
    }

    private fun arr(): List<Any?> {
        i++
        val out = mutableListOf<Any?>()
        ws()
        if (s[i] == ']') {
            i++
            return out
        }
        while (true) {
            out += value()
            ws()
            if (s[i++] == ']') return out
        }
    }

    private fun obj(): Map<String, Any?> {
        i++
        val out = linkedMapOf<String, Any?>()
        ws()
        if (s[i] == '}') {
            i++
            return out
        }
        while (true) {
            ws()
            val k = str()
            ws()
            check(s[i++] == ':')
            out[k] = value()
            ws()
            if (s[i++] == '}') return out
        }
    }
}

/** Minimal RFC 4180 reader, test only. */
private fun parseCsv(s: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var i = 0

    fun endField() {
        row += field.toString()
        field.clear()
    }
    while (i < s.length) {
        val c = s[i]
        if (quoted) {
            when {
                c != '"' -> field.append(c)
                s.getOrNull(i + 1) == '"' -> field.append('"').also { i++ }
                else -> quoted = false
            }
        } else if (c == '"') {
            quoted = true
        } else if (c == ',') {
            endField()
        } else if (c == '\r' && s.getOrNull(i + 1) == '\n') {
            endField()
            rows += row.toList()
            row.clear()
            i++
        } else {
            field.append(c)
        }
        i++
    }
    check(!quoted && field.isEmpty() && row.isEmpty()) { "csv must end with a line break outside quotes" }
    return rows
}

class ExportTest :
    FunSpec({
        test("json: parses back to the same lists and items, in order") {
            checkAll(listsArb) { lists ->
                val root = JsonReader(Export.toJson(at, lists)).parse() as Map<*, *>
                root.keys.toList() shouldBe listOf("format", "version", "exportedAt", "lists")
                root["format"] shouldBe "tally-export"
                root["version"] shouldBe 1
                root["exportedAt"] shouldBe "2026-12-06T10:15:30Z"
                val expected =
                    lists.map { l ->
                        mapOf(
                            "name" to l.list.name,
                            "kind" to
                                l.list.kind.name
                                    .lowercase(),
                            "shared" to (l.list.sharedWith != null),
                            "items" to
                                l.items.map {
                                    mapOf(
                                        "name" to it.name,
                                        "have" to it.have,
                                        "releaseYear" to it.releaseYear,
                                        "reReleaseYear" to it.reReleaseYear,
                                    )
                                },
                        )
                    }
                root["lists"] shouldBe expected
            }
        }

        test("json: no uid, id or email in the output") {
            checkAll(listsArb) { lists ->
                val out = Export.toJson(at, lists)
                out shouldNotContain "secret"
                out shouldNotContain "\"id\""
                out shouldNotContain "createdBy"
            }
        }

        test("json: control characters are escaped, non-BMP characters kept as they are") {
            val item = ListItem("i", "a\u0001🎬\n\"", false, null, null, "u", at, at, "u")
            val list = ExportedList(TallyList("l", ListKind.PLAIN, "x", "u", null, at, at, 1, 0), listOf(item))
            val out = Export.toJson(at, listOf(list))
            out shouldNotContain "\u0001"
            out shouldNotContain "\n\"" // the raw line break
            (out.contains("\\u0001")) shouldBe true
            (out.contains("🎬")) shouldBe true
        }

        test("json: no lists is an empty array") {
            Export.toJson(at, emptyList()) shouldBe
                "{\"format\":\"tally-export\",\"version\":1,\"exportedAt\":\"2026-12-06T10:15:30Z\",\"lists\":[]}"
        }

        test("csv: header, one row per item, fields parse back (commas, quotes, line breaks, non-BMP kept)") {
            checkAll(listsArb) { lists ->
                val rows = parseCsv(Export.toCsv(lists))
                rows.first() shouldBe listOf("list", "type", "item", "have", "releaseYear", "reReleaseYear")
                val expected =
                    lists.flatMap { l ->
                        l.items.map {
                            listOf(
                                l.list.name,
                                l.list.kind.name
                                    .lowercase(),
                                it.name,
                                it.have.toString(),
                                it.releaseYear?.toString().orEmpty(),
                                it.reReleaseYear?.toString().orEmpty(),
                            )
                        }
                    }
                rows.drop(1) shouldBe expected
            }
        }

        test("csv: no uid, id or email in the output") {
            checkAll(listsArb) { lists -> Export.toCsv(lists) shouldNotContain "secret" }
        }

        test("csv: exact text, quoting only where needed, CRLF line ends, empty list gives no rows") {
            val items =
                listOf(
                    ListItem("i", "Milk, 2%", true, 1999, null, "u", at, at, "u"),
                    ListItem("i", "Say \"hi\"", false, null, 2001, "u", at, at, "u"),
                    ListItem("i", "two\nlines", false, null, null, "u", at, at, "u"),
                )
            val full = ExportedList(TallyList("l", ListKind.COLLECTION, "Films", "u", "h", at, at, 3, 1), items)
            val empty = ExportedList(TallyList("l2", ListKind.PLAIN, "Empty", "u", null, at, at, 0, 0), emptyList())
            Export.toCsv(listOf(full, empty)) shouldBe
                "list,type,item,have,releaseYear,reReleaseYear\r\n" +
                "Films,collection,\"Milk, 2%\",true,1999,\r\n" +
                "Films,collection,\"Say \"\"hi\"\"\",false,,2001\r\n" +
                "Films,collection,\"two\nlines\",false,,\r\n"
            Export.toCsv(emptyList()) shouldBe "list,type,item,have,releaseYear,reReleaseYear\r\n"
        }
    })
