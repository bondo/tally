package dk.bjarkebjarke.tally.architecture

import java.io.File

/**
 * Previews (checklist section 2, M2-163.2, M2-163.3): a file with a screen or component has at least one preview
 * function, and each preview function carries `@PreviewLightDark`, `@PreviewFontScale` and `@Preview(locale = "da")`.
 * A file has a screen or component when it calls a composable of `androidx.compose.foundation` or `material3`; the
 * theme, state holders and the app's own composables do not count. Comments do not count.
 */
object PreviewRules {
    private val annotatedFun =
        Regex(
            """((?:@[\w.]+(?:\s*\((?:[^()]|\([^()]*\))*\))?\s*)+)""" +
                """(?:(?:private|internal|public)\s+)?fun\s+(?:[\w.]+\.)?(\w+)""",
        )
    private val previewAnnotation =
        Regex("""@(?:[\w.]+\.)?Preview(?:LightDark|FontScale|ScreenSizes|DynamicColors)?\b""")
    private val lightDark = Regex("""@(?:[\w.]+\.)?PreviewLightDark\b""")
    private val fontScale = Regex("""@(?:[\w.]+\.)?PreviewFontScale\b""")
    private val plainPreview = Regex("""@(?:[\w.]+\.)?Preview\s*\(([^()]*)\)""")
    private val composeUi =
        Regex(
            """^import\s+androidx\.compose\.(?:foundation|material3)\.(?:\w+\.)*([A-Z]\w*)(?:\s+as\s+(\w+))?\s*$""",
            RegexOption.MULTILINE,
        )
    private val qualifiedCall =
        Regex("""\bandroidx\.compose\.(?:foundation|material3)\.(?:\w+\.)*[A-Z]\w*\s*[({]""")

    // Imported by a capital name and called like a composable, but they draw nothing.
    private val drawsNothing =
        setOf(
            "BorderStroke",
            "InlineTextContent",
            "KeyboardActions",
            "KeyboardOptions",
            "MaterialTheme",
            "MutableInteractionSource",
            "PaddingValues",
            "RoundedCornerShape",
            "SnackbarHostState",
            "Typography",
        )
    private val locale = Regex("""\blocale\b""")
    private val danish = Regex("""locale\s*=\s*"da"""")

    /** One line per fault in [files], each given relative to [dir]; a file that is not there is a fault too. */
    fun violations(
        dir: File,
        files: List<String>,
    ): List<String> =
        files.flatMap { name ->
            val file = File(dir, name)
            if (file.isFile) faults(name, file.readText()) else listOf("$name: no such file")
        }

    private fun faults(
        name: String,
        source: String,
    ): List<String> {
        val code = ArchitectureRules.blankCommentsAndStrings(source)
        val previews = previews(code)
        if (previews.isEmpty()) return listOf("$name: no preview function")
        return previews.flatMap { preview ->
            val block = preview.groups[1]!!.range
            val annotations = code.substring(block)
            missing(annotations, source.substring(block))
                .map { annotation -> "$name: ${preview.groupValues[2]} has no $annotation" }
        }
    }

    // [code] is the annotation block with comments and strings blanked, [source] the same characters as written.
    private fun missing(
        code: String,
        source: String,
    ): List<String> =
        listOfNotNull(
            "@PreviewLightDark".takeUnless { lightDark.containsMatchIn(code) },
            "@PreviewFontScale".takeUnless { fontScale.containsMatchIn(code) },
            "@Preview(locale = \"da\")".takeUnless {
                plainPreview.findAll(code).any { match -> namesDanish(code, source, match.range) }
            },
        )

    // `locale` must be in the code (a comment is blanked there) and be followed by "da" as written.
    private fun namesDanish(
        code: String,
        source: String,
        annotation: IntRange,
    ): Boolean =
        locale.findAll(code.substring(annotation)).any {
            danish.matchesAt(
                source,
                annotation.first + it.range.first,
            )
        }

    /** One line per fault in the Kotlin files under [dir]; no file there is a fault too. */
    fun appViolations(dir: File): List<String> {
        val sources =
            dir
                .walk()
                .filter { it.extension == "kt" }
                .sortedBy { it.path }
                .toList()
        if (sources.isEmpty()) return listOf("$dir: no Kotlin file")
        return sources.flatMap { file ->
            val name = file.relativeTo(dir).invariantSeparatorsPath
            val source = file.readText()
            val code = ArchitectureRules.blankCommentsAndStrings(source)
            if (drawsUi(code) || previews(code).isNotEmpty()) faults(name, source) else emptyList()
        }
    }

    private fun drawsUi(code: String): Boolean {
        val body = code.lineSequence().filterNot { it.startsWith("import ") }.joinToString("\n")
        val called =
            composeUi.findAll(code).any { import ->
                val (name, alias) = import.destructured
                name !in drawsNothing && callOf(name, alias.ifEmpty { name }).containsMatchIn(body)
            }
        return called || qualifiedCall.containsMatchIn(body)
    }

    // A call of [written], also with type arguments; of a `...Defaults` object, a composable member such as DragHandle.
    private fun callOf(
        name: String,
        written: String,
    ): Regex {
        val member = if (name.endsWith("Defaults")) """(?:\.[A-Z]\w*)?""" else ""
        return Regex("""(?<![\w.])$written$member\s*(?:<[^<>(){}\n]*>)?\s*[({]""")
    }

    private fun previews(code: String): List<MatchResult> =
        annotatedFun.findAll(code).filter { previewAnnotation.containsMatchIn(it.groupValues[1]) }.toList()
}
