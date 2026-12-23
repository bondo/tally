package dk.bjarkebjarke.tally.architecture

import java.io.File

/**
 * Previews (checklist section 2, M2-163.2): a file with a screen or component has at least one preview function, and
 * each preview function carries `@PreviewLightDark`, `@PreviewFontScale` and `@Preview(locale = "da")`. Comments do
 * not count.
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
        val previews =
            annotatedFun
                .findAll(
                    code,
                ).filter { previewAnnotation.containsMatchIn(it.groupValues[1]) }
                .toList()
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

    /** One line per fault in the Kotlin files under [dir]. */
    fun appViolations(dir: File): List<String> = violations(dir, emptyList())
}
