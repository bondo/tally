package dk.bjarkebjarke.tally.testing.android

/**
 * #1074: a field of a Firestore REST document answer, parsed without org.json so a JVM test covers it. The answer is
 * cut into its string literals with the brace depth each starts at; a value that merely contains `"name": {` is one
 * literal, so it never matches.
 */
object RestFields {
    private class Literal(
        val text: String,
        val depth: Int,
    )

    /** The `stringValue` of the field [name] of [body], a REST document, or null (absent, other type). */
    fun string(
        body: String,
        name: String,
    ): String? {
        val literals = literals(body)
        val at = literals.indexOfFirst { it.depth == FIELD_DEPTH && it.text == name }
        val type = literals.getOrNull(at + 1)
        return if (at >= 0 && type?.text == "stringValue" && type.depth == FIELD_DEPTH + 1) {
            literals.getOrNull(at + 2)?.text
        } else {
            null
        }
    }

    private fun literals(body: String): List<Literal> {
        val out = mutableListOf<Literal>()
        var depth = 0
        var i = 0
        while (i < body.length) {
            when (body[i]) {
                '{' -> {
                    depth++
                }

                '}' -> {
                    depth--
                }

                '"' -> {
                    val text = StringBuilder()
                    i = readString(body, i, text)
                    out += Literal(text.toString(), depth)
                }
            }
            i++
        }
        return out
    }

    /** Reads the string starting at the quote [start] into [out], unescaped; answers the index of its closing quote. */
    private fun readString(
        body: String,
        start: Int,
        out: StringBuilder,
    ): Int {
        var i = start + 1
        while (i < body.length && body[i] != '"') {
            if (body[i] == '\\' && i + 1 < body.length) {
                i++
                when (val c = body[i]) {
                    'n' -> {
                        out.append('\n')
                    }

                    't' -> {
                        out.append('\t')
                    }

                    'r' -> {
                        out.append('\r')
                    }

                    'b' -> {
                        out.append('\b')
                    }

                    'f' -> {
                        out.append('\u000c')
                    }

                    'u' -> {
                        out.append(body.substring(i + 1, i + 1 + UNICODE_DIGITS).toInt(HEX).toChar())
                        i += UNICODE_DIGITS
                    }

                    else -> {
                        out.append(c)
                    }
                }
            } else {
                out.append(body[i])
            }
            i++
        }
        return i
    }

    /** The document object is depth 1, its `fields` object depth 2: a field's name starts at depth 2. */
    private const val FIELD_DEPTH = 2
    private const val HEX = 16
    private const val UNICODE_DIGITS = 4
}
