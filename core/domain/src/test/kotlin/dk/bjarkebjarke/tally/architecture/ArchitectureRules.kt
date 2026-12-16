package dk.bjarkebjarke.tally.architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import java.io.File

/**
 * Architecture rules (P7, P25). Konsist scopes a directory to its Kotlin files; the checks run on each file's text
 * with comments and string literal text blanked (code inside `${...}` templates is kept), so a rule never fires on
 * prose but does fire on code hidden in a template. Line numbers are preserved.
 *
 * The UI rule is: outside the theme, no `Color(` call that starts with a number or a named `red`, `green`, `blue`,
 * `alpha`, `color` or `value` argument (also when the arguments start on the next line), no named hue constant
 * (`Color.Red`, `Color.Black`, `Color.Gray` and so on; `Color.Transparent` and `Color.Unspecified` are not a colour
 * choice and stay allowed), no `Dp(` or `TextUnit(`, and no `.dp`, `.sp` or `.em` at all (so `16.dp`, `0.5.dp`, `n.dp`
 * and `2.em` all fail); import lines are not code. Matches are found in the whole file text, so a call split over
 * several lines is reported at the line where it starts.
 */
object ArchitectureRules {
    private val floatingPatterns =
        listOf(
            Regex("""\b(Float|Double)\b"""),
            Regex("""\bto(Float|Double)(OrNull)?\b"""),
            // Floating-point arrays, streams and helpers whose names only contain Float or Double.
            Regex("""\b(?:to)?(?:Float|Double)Array\b|\b(?:float|double)ArrayOf\b|\bDoubleStream\b"""),
            // `.average` on a summary-statistics object is left out on purpose: `average` is a plain identifier
            // that whole-number domain code may use; `average(` calls are caught below.
            Regex(
                """\b(?:(?:flat)?[mM]apToDouble|sumByDouble|asDoubleStream|nextGaussian|OptionalDouble|""" +
                    """Double(?:SummaryStatistics|Adder|Accumulator))\b""",
            ),
            // BigDecimal is exact but not whole-number; BigInteger stays allowed.
            Regex("""\b(?:BigDecimal|toBigDecimal(?:OrNull)?)\b"""),
            Regex("""\bnext(Float|Double)\b"""),
            Regex("""(?<![\w.])\d[\d_]*\.\d[\d_]*(?:[eE][+-]?\d+)?[fF]?\b"""),
            Regex("""(?<![\w.])\.\d"""),
            Regex("""\b\d[\d_]*(?:\.\d+)?[eE][+-]?\d+[fF]?\b"""),
            Regex("""\b\d[\d_]*[fF]\b"""),
            Regex("""\b(?:Strict)?Math\."""),
            Regex("""\baverage\("""),
            // Only whole-number helpers of kotlin.math are allowed.
            Regex("""\bkotlin\.math\.(?!(?:abs|min|max|sign|absoluteValue)\b)(?:\w+|\*)"""),
        )

    private val rawUiPatterns =
        listOf(
            Regex("""\bColor\(\s*(?:\d|(?:red|green|blue|alpha|color|value)\s*=)"""),
            Regex("""\bColor\.(?:Black|DarkGray|Gray|LightGray|White|Red|Green|Blue|Yellow|Cyan|Magenta)\b"""),
            Regex("""\b(?:Dp|TextUnit)\("""),
            Regex("""\.(?:dp|sp|em)\b"""),
        )

    private val importLine = Regex("""^\s*import\s""")

    fun scannedFileCount(dir: File): Int = files(dir).size

    /** A scanned Kotlin file: its path below the scanned directory and its text with comments and strings blanked. */
    internal class CodeFile(
        val name: String,
        val text: String,
    )

    internal fun codeFiles(dir: File): List<CodeFile> =
        files(dir).map {
            CodeFile(File(it.path).canonicalFile.relativeTo(dir.canonicalFile).path, blankCommentsAndStrings(it.text))
        }

    fun floatingPointViolations(dir: File): List<String> =
        violations(dir, floatingPatterns, skipImports = false) { true }

    /** Raw colors and dp/sp values are allowed only in the theme: a `theme` directory or `Theme.kt` under [dir]. */
    fun rawUiValueViolations(dir: File): List<String> =
        violations(dir, rawUiPatterns, skipImports = true) { relativeParts(dir, it).let { parts -> !isTheme(parts) } }

    private val composableFun =
        Regex(
            """@Composable(?:\s*\([^)]*\))?\s+(?:@\w+(?:\([^)]*\))?\s+)*""" +
                """(?:(?:public|private|internal|inline|suspend|override|open)\s+)*fun\s+""" +
                """(?:<[^(]*?>\s*)?[\w.]+\s*\(""",
        )
    private val noOpLambda = Regex("""\{\s*(?:\w+\s*(?:,\s*\w+\s*)*->\s*)?}""")
    private val callbackParam = Regex("""^on[A-Z]\w*\s*:""")
    private val justifiedComment = Regex("""//\s*justified:(.*)$""")
    private val justifiedWord = Regex("""[A-Za-z]{2,}""")

    /**
     * A function-typed parameter named `on[A-Z]...` of a `@Composable` function under [dir] must not default to a
     * no-op lambda (`{}`, `{ _ -> }`, `{ _, _ -> }`): a caller that forgets the callback would compile and do nothing
     * (bug #945). A `// justified: <reason>` of at least three words on the parameter's line allows it.
     */
    fun noOpCallbackDefaultViolations(dir: File): List<String> =
        files(dir).flatMap { file ->
            val name = File(file.path).canonicalFile.relativeTo(dir.canonicalFile).path
            val text = blankCommentsAndStrings(file.text)
            val raw = file.text.split('\n')
            composableFun
                .findAll(text)
                .flatMap { match -> noOpParams(text, match.range.last + 1) }
                .map { lineIndex(text, it) }
                .filterNot { isJustified(raw.getOrElse(it) { "" }) }
                .map { "$name:${it + 1}: ${raw[it].trim()}" }
                .toList()
        }

    /**
     * Action bundles (M2-89.1): an `on[A-Z]` constructor parameter of a `data class *Actions` must not default to a
     * no-op lambda, and a parameter whose type name ends in `Actions` (of a `@Composable` function or of such a data
     * class) must have no default at all: a caller that leaves a bundle out would compile and do nothing (bug #945).
     * The same `// justified:` rule applies.
     */
    fun noOpActionsDefaultViolations(dir: File): List<String> =
        files(dir).flatMap { file ->
            val name = File(file.path).canonicalFile.relativeTo(dir.canonicalFile).path
            val text = blankCommentsAndStrings(file.text)
            val raw = file.text.split('\n')
            val composables = composableFun.findAll(text).map { it.range.last + 1 to false }
            val bundles = actionsDataClass.findAll(text).map { it.range.last + 1 to true }
            (composables + bundles)
                .flatMap { (start, bundle) -> actionsOffsets(text, start, bundle) }
                .map { lineIndex(text, it) }
                .distinct()
                .filterNot { isJustified(raw.getOrElse(it) { "" }) }
                .sorted()
                .map { "$name:${it + 1}: ${raw[it].trim()}" }
                .toList()
        }

    private val actionsDataClass = Regex("""\bdata\s+class\s+\w*Actions\s*\(""")
    private val actionsType = Regex(""":\s*[\w.]*Actions\??\s*$""")
    private val valPrefix = Regex("""^(?:(?:public|private|internal)\s+)?val\s+""")

    // Offsets of the parameters of the list starting at [start] that break the bundle rule.
    private fun actionsOffsets(
        text: String,
        start: Int,
        bundle: Boolean,
    ): List<Int> =
        ParamSplitter(text, start).parts().mapNotNull { (from, to) ->
            val param = text.substring(from, to)
            val lead = param.length - param.trimStart().length
            val body = param.trimStart().replace(valPrefix, "")
            val eq = topLevelEquals(body)
            val bad =
                eq >= 0 &&
                    (
                        actionsType.containsMatchIn(body.substring(0, eq).trimEnd()) ||
                            (bundle && callbackParam.containsMatchIn(body) && hasNoOpDefault(body))
                    )
            if (bad) from + lead else null
        }

    private fun topLevelEquals(param: String): Int {
        var depth = 0
        for (k in param.indices) {
            if (param[k] == '=' && depth == 0 && param.getOrNull(k + 1) != '=') return k
            depth += depthDelta(param, k)
        }
        return -1
    }

    private fun isJustified(line: String): Boolean =
        justifiedComment.find(line)?.let { justifiedWord.findAll(it.groupValues[1]).count() >= 3 } ?: false

    // Offsets of the callback parameters whose default is a no-op lambda, for the parameter list starting at [start].
    private fun noOpParams(
        text: String,
        start: Int,
    ): List<Int> {
        val splitter = ParamSplitter(text, start)
        return splitter.parts().mapNotNull { (from, to) -> noOpOffset(text, from, to) }
    }

    /**
     * Splits a parameter list at its top-level commas. `<` and `>` are type brackets only in a parameter's type, never
     * in its default (`width > 600`, `{ it > 0 }`), so a comparison does not hide a later parameter.
     */
    private class ParamSplitter(
        private val text: String,
        private val start: Int,
    ) {
        private var depth = 0
        private var angle = 0
        private var inDefault = false

        fun parts(): List<Pair<Int, Int>> {
            val parts = mutableListOf<Pair<Int, Int>>()
            var from = start
            var i = start
            while (i < text.length && !(depth == 0 && text[i] == ')')) {
                if (step(i)) {
                    parts += from to i
                    from = i + 1
                }
                i++
            }
            return parts + (from to i)
        }

        // True when the character at [i] ends a parameter.
        private fun step(i: Int): Boolean {
            val c = text[i]
            when {
                c in "([{" -> depth++
                c in ")]}" -> depth--
                depth == 0 -> return topLevel(i)
            }
            return false
        }

        private fun topLevel(i: Int): Boolean {
            val c = text[i]
            val ends = c == ',' && angle == 0
            if (ends) inDefault = false
            if (c == '=' && angle == 0 && text.getOrNull(i + 1) != '=') inDefault = true
            if (!inDefault && c == '<') angle++
            if (!inDefault && c == '>' && text.getOrNull(i - 1) != '-') angle = maxOf(0, angle - 1)
            return ends
        }
    }

    private fun depthDelta(
        text: String,
        i: Int,
    ): Int =
        when (text[i]) {
            '(', '[', '{', '<' -> 1
            ')', ']', '}' -> -1
            '>' -> if (i > 0 && text[i - 1] == '-') 0 else -1
            else -> 0
        }

    private fun noOpOffset(
        text: String,
        from: Int,
        to: Int,
    ): Int? {
        val param = text.substring(from, to)
        val lead = param.length - param.trimStart().length
        val body = param.trimStart()
        return if (callbackParam.containsMatchIn(body) && hasNoOpDefault(body)) from + lead else null
    }

    private fun hasNoOpDefault(param: String): Boolean {
        var depth = 0
        var result = false
        var k = 0
        while (k < param.length) {
            if (param[k] == '=' && depth == 0 && param.getOrNull(k + 1) != '=') {
                result = "->" in param.substring(0, k) && noOpLambda.matches(param.substring(k + 1).trim())
                break
            }
            depth += depthDelta(param, k)
            k++
        }
        return result
    }

    // Judged on the path below the scanned directory only, so where the repository is checked out does not matter.
    private fun relativeParts(
        dir: File,
        file: KoFileDeclaration,
    ): List<String> =
        File(file.path)
            .canonicalFile
            .relativeTo(dir.canonicalFile)
            .path
            .split('/', '\\')

    private fun isTheme(parts: List<String>): Boolean = "theme" in parts.dropLast(1) || parts.last() == "Theme.kt"

    private fun files(dir: File): List<KoFileDeclaration> =
        if (dir.exists()) Konsist.scopeFromDirectory(relativeToProjectRoot(dir)).files else emptyList()

    // Konsist resolves directories against the project root (has settings.gradle.kts), not the working dir.
    private fun relativeToProjectRoot(dir: File): String {
        val root =
            generateSequence(
                File("").canonicalFile,
            ) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        return dir.canonicalFile.relativeTo(root).path
    }

    private fun violations(
        dir: File,
        patterns: List<Regex>,
        skipImports: Boolean,
        applies: (KoFileDeclaration) -> Boolean,
    ): List<String> =
        files(dir).filter(applies).flatMap { file ->
            val name = File(file.path).canonicalFile.relativeTo(dir.canonicalFile).path
            val text = blankCommentsAndStrings(file.text)
            val lines = text.split('\n')
            patterns
                .flatMap { pattern ->
                    pattern
                        .findAll(text)
                        .map { lineIndex(text, it.range.first) }
                        .distinct()
                        .toList()
                }.filterNot { skipImports && importLine.containsMatchIn(lines[it]) }
                .sorted()
                .map { "$name:${it + 1}: ${lines[it].trim()}" }
        }

    // Zero-based line of a character offset; matches run over the whole text so a call may span several lines.
    internal fun lineIndex(
        text: String,
        offset: Int,
    ): Int = text.take(offset).count { it == '\n' }

    internal fun blankCommentsAndStrings(text: String): String = Blanker(text).run()

    /** Replaces comments (nested block comments too) and string text by spaces; keeps newlines and template code. */
    private class Blanker(
        private val src: String,
    ) {
        private val out = StringBuilder(src.length)
        private var i = 0

        fun run(): String {
            code(inTemplate = false)
            return out.toString()
        }

        private fun keep() {
            out.append(src[i++])
        }

        private fun blank() {
            out.append(if (src[i] == '\n') '\n' else ' ')
            i++
        }

        private fun code(inTemplate: Boolean) {
            var depth = 0
            while (i < src.length) {
                val c = src[i]
                if (inTemplate && c == '}' && depth == 0) return
                if (inTemplate) depth += braceDelta(c)
                if (!skipCommentOrLiteral()) keep()
            }
        }

        private fun braceDelta(c: Char): Int =
            when (c) {
                '{' -> 1
                '}' -> -1
                else -> 0
            }

        /** Consumes a comment or a literal starting at the cursor; false when the cursor is on plain code. */
        private fun skipCommentOrLiteral(): Boolean =
            when {
                src.startsWith("//", i) -> {
                    while (i < src.length && src[i] != '\n') blank()
                    true
                }

                src.startsWith("/*", i) -> {
                    blockComment()
                    true
                }

                src.startsWith("\"\"\"", i) -> {
                    string(raw = true)
                    true
                }

                src[i] == '"' -> {
                    string(raw = false)
                    true
                }

                src[i] == '\'' -> {
                    charLiteral()
                    true
                }

                else -> {
                    false
                }
            }

        private fun blockComment() {
            var depth = 0
            do {
                when {
                    src.startsWith("/*", i) -> {
                        depth++
                        blank()
                        blank()
                    }

                    src.startsWith("*/", i) -> {
                        depth--
                        blank()
                        blank()
                    }

                    else -> {
                        blank()
                    }
                }
            } while (depth > 0 && i < src.length)
        }

        private fun charLiteral() {
            blank()
            while (i < src.length && src[i] != '\'' && src[i] != '\n') {
                if (src[i] == '\\' && i + 1 < src.length) blank()
                blank()
            }
            if (i < src.length && src[i] == '\'') blank()
        }

        private fun string(raw: Boolean) {
            repeat(if (raw) 3 else 1) { blank() }
            while (i < src.length && !atStringEnd(raw)) stringPart(raw)
            endString(raw)
        }

        // A plain string also ends at a line break (unterminated), which is left for the code scanner.
        private fun atStringEnd(raw: Boolean): Boolean =
            if (raw) src.startsWith("\"\"\"", i) else src[i] == '"' || src[i] == '\n'

        private fun endString(raw: Boolean) {
            if (i >= src.length) return
            if (raw) {
                while (i < src.length && src[i] == '"') blank()
            } else if (src[i] == '"') {
                blank()
            }
        }

        private fun stringPart(raw: Boolean) {
            when {
                !raw && src[i] == '\\' && i + 1 < src.length -> {
                    blank()
                    blank()
                }

                src.startsWith("\${", i) -> {
                    template()
                }

                else -> {
                    blank()
                }
            }
        }

        private fun template() {
            blank()
            blank()
            code(inTemplate = true)
            if (i < src.length) blank()
        }
    }
}
