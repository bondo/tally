package dk.bjarkebjarke.tally.data.shape

import java.io.File

/** A fixture's write as recorded: the shape without its values. */
internal data class Recorded(
    val method: String,
    val path: String,
    val actor: String,
    val batch: String?,
    val fields: Map<String, String>,
)

/** A checked-in write-shape set (firebase/test/compat/compat-N.json), read by the shape tests. */
internal class ShapeFixture(
    val name: String,
    val writes: Map<String, Recorded>,
) {
    /** What differs between this fixture and [actual], one line each, naming the write and the field. */
    fun differences(actual: List<WriteShape>): List<String> {
        val now = byId(actual.map { it.id to it })
        val lines = mutableListOf<String>()
        (writes.keys - now.keys).forEach { lines += "write $it: in $name, not sent any more" }
        (now.keys - writes.keys).forEach { lines += "write $it: sent now, not in $name" }
        for ((id, shape) in now) writes[id]?.let { lines += compare(id, it, shape) }
        return lines
    }

    private fun compare(
        id: String,
        was: Recorded,
        shape: WriteShape,
    ): List<String> {
        val lines = mutableListOf<String>()
        if (was.method != shape.method.wire) lines += "write $id: method ${was.method} -> ${shape.method.wire}"
        if (was.path != shape.path) lines += "write $id: path ${was.path} -> ${shape.path}"
        if (was.actor != shape.actor) lines += "write $id: actor ${was.actor} -> ${shape.actor}"
        if (was.batch != shape.batch) lines += "write $id: batch ${was.batch} -> ${shape.batch}"
        val types = shape.types()
        (was.fields.keys - types.keys).forEach { lines += "write $id: field $it dropped (or renamed)" }
        (types.keys - was.fields.keys).forEach { lines += "write $id: field $it is new (or renamed)" }
        for ((field, type) in types) {
            val before = was.fields[field]
            if (before != null && before != type) lines += "write $id: field $field type $before -> $type"
        }
        return lines
    }

    companion object {
        /** [pairs] as a map; an id twice would hide one write from the check, so it is an error. */
        private fun <T> byId(pairs: List<Pair<String, T>>): Map<String, T> {
            val ids = pairs.map { it.first }
            val twice =
                ids
                    .groupingBy { it }
                    .eachCount()
                    .filterValues { it > 1 }
                    .keys
            require(twice.isEmpty()) { "duplicate write id ${twice.joinToString()}" }
            return pairs.toMap()
        }

        /** The fixture with the highest number in [dir]. */
        fun newest(dir: File): ShapeFixture =
            checkNotNull(
                dir
                    .listFiles { f -> Regex("compat-\\d+\\.json").matches(f.name) }
                    ?.maxByOrNull {
                        it.name
                            .removePrefix("compat-")
                            .removeSuffix(".json")
                            .toInt()
                    },
            ) { "no compat-N.json in $dir" }.let { parse(it.readText()) }

        fun parse(text: String): ShapeFixture {
            val root = Json(text).value() as Map<*, *>
            val writes =
                byId(
                    (root["writes"] as List<*>).map { entry ->
                        val w = entry as Map<*, *>
                        w["id"] as String to
                            Recorded(
                                w["method"] as String,
                                w["path"] as String,
                                w["actor"] as String,
                                w["batch"] as String?,
                                (w["fields"] as Map<*, *>).entries.associate { it.key as String to it.value as String },
                            )
                    },
                )
            return ShapeFixture(root["shapeSet"] as String, writes)
        }

        /**
         * [shapes] as the fixture file's text, laid out as Prettier (printWidth 100) leaves it, as firebase/'s
         * `format:check` demands: fields on one line when they fit, else one a line, in name order.
         */
        fun render(
            name: String,
            shapes: List<WriteShape>,
        ): String {
            fun q(s: String?) = if (s == null) "null" else "\"$s\""
            val writes =
                shapes.joinToString(",\n") { s ->
                    val fields =
                        s
                            .types()
                            .toSortedMap()
                            .entries
                            .map { "${q(it.key)}: ${q(it.value)}" }
                    val inline = "      \"fields\": { ${fields.joinToString(", ")} }"
                    val laidOut =
                        when {
                            fields.isEmpty() -> "      \"fields\": {}"
                            inline.length <= PRINT_WIDTH -> inline
                            else -> fields.joinToString(",\n", "      \"fields\": {\n", "\n      }") { "        $it" }
                        }
                    listOf(
                        "    {",
                        "      \"id\": ${q(s.id)},",
                        "      \"method\": ${q(s.method.wire)},",
                        "      \"path\": ${q(s.path)},",
                        "      \"actor\": ${q(s.actor)},",
                        "      \"batch\": ${q(s.batch)},",
                        laidOut,
                        "    }",
                    ).joinToString("\n")
                }
            return "{\n  \"shapeSet\": ${q(name)},\n  \"writes\": [\n$writes\n  ]\n}\n"
        }

        private const val PRINT_WIDTH = 100
    }
}

/** Enough JSON for the fixtures: objects, arrays, strings without escapes, and null. */
private class Json(
    private val text: String,
) {
    private var at = 0

    fun value(): Any? {
        skip()
        return when (text[at]) {
            '{' -> {
                obj()
            }

            '[' -> {
                list()
            }

            '"' -> {
                string()
            }

            else -> {
                check(text.startsWith("null", at)) { "bad JSON at $at" }
                at += 4
                null
            }
        }
    }

    private fun skip() {
        while (text[at].isWhitespace()) at++
    }

    private fun string(): String {
        val end = text.indexOf('"', at + 1)
        return text.substring(at + 1, end).also { at = end + 1 }
    }

    private fun obj(): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>()
        at++
        skip()
        while (text[at] != '}') {
            val key = string()
            skip()
            at++ // the colon
            map[key] = value()
            skip()
            if (text[at] == ',') at++
            skip()
        }
        at++
        return map
    }

    private fun list(): List<Any?> {
        val list = mutableListOf<Any?>()
        at++
        skip()
        while (text[at] != ']') {
            list += value()
            skip()
            if (text[at] == ',') at++
            skip()
        }
        at++
        return list
    }
}
