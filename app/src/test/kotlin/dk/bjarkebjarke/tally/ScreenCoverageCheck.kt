package dk.bjarkebjarke.tally

/** One row of the coverage list in :app androidTest: a screen, its root test tag, the emulator test that opens it. */
data class CoverageEntry(
    val screen: String,
    val tag: String,
    val test: String,
)

/** A root with no emulator test yet and why: the check verifies the name exists and that a reason is given. */
data class NotCovered(
    val screen: String,
    val reason: String,
)

/**
 * M2-59 (owner decision 7576375018, F12): every screen and dialog root has an emulator test that opens it. It reads
 * sources, as the emulator tests are not on the JVM's classpath. A root is a composable that is not private and whose
 * name ends in Screen, Dialog, Dialogs or Sheet (private ones are parts of a root); an entry's tag must be a constant
 * that a `testTag(...)` in the screen's own file uses.
 */
object ScreenCoverageCheck {
    private const val ANNOTATIONS = """(?:@\w+(?:\([^)]*\))?\s+)*"""
    private val screen =
        Regex(
            """@Composable\s+$ANNOTATIONS(?:(?:internal|public)\s+)?fun\s+(\w+(?:Screen|Dialog|Dialogs|Sheet))\s*\(""",
        )
    private val constant = Regex("""const\s+val\s+(\w+)\s*=\s*"([^"]*)"""")
    private val testTag = Regex("""testTag\(([^)]*)\)""")
    private val constantName = Regex("""[A-Z][A-Z0-9_]*""")
    private val entry = Regex("""ScreenCoverage\(\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)",?\s*\)""")

    fun screens(sources: Collection<String>): Set<String> =
        sources.flatMap { source -> screen.findAll(source).map { it.groupValues[1] } }.toSet()

    /** Per screen, the tags its own file uses as a test tag: a tag of another screen does not count. */
    fun tags(sources: Collection<String>): Map<String, Set<String>> {
        val values = sources.flatMap { s -> constant.findAll(s).map { it.groupValues[1] to it.groupValues[2] } }.toMap()
        return sources
            .flatMap { s ->
                val used =
                    testTag
                        .findAll(s)
                        .flatMap { call -> constantName.findAll(call.groupValues[1]).map { it.value } }
                        .mapNotNull { values[it] }
                        .toSet()
                screens(listOf(s)).map { it to used }
            }.toMap()
    }

    fun entries(listSource: String): List<CoverageEntry> =
        entry
            .findAll(
                listSource,
            ).map { CoverageEntry(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
            .toList()

    /** What is wrong with [entries] against the app's [screens] and [tags] and the emulator tests in [testSources]. */
    fun exclusions(listSource: String): List<NotCovered> = listOf(listSource).drop(1).map { NotCovered(it, it) }

    fun problems(
        screens: Set<String>,
        tags: Map<String, Set<String>>,
        entries: List<CoverageEntry>,
        exclusions: List<NotCovered>,
        testSources: Collection<String>,
    ): List<String> {
        val unused = exclusions.size.let { listOf<String>() }
        val missing =
            (
                screens -
                    entries
                        .map {
                            it.screen
                        }.toSet()
            ).sorted().map { "$it: no entry in the coverage list" }
        val twice =
            entries
                .groupBy { it.screen }
                .filterValues { it.size > 1 }
                .keys
                .sorted()
                .map { "$it: listed twice" }
        val each =
            entries.flatMap { e ->
                buildList {
                    if (e.screen !in screens) add("${e.screen}: no such screen or dialog root in the app")
                    if (e.tag !in
                        tags[e.screen].orEmpty()
                    ) {
                        add("${e.screen}: tag \"${e.tag}\" is not used as a test tag in the file of ${e.screen}")
                    }
                    if (!testExists(e.test, testSources)) add("${e.screen}: test ${e.test} does not exist")
                }
            }
        return unused + missing + twice + each
    }

    private fun testExists(
        test: String,
        sources: Collection<String>,
    ): Boolean {
        val (type, method) = test.split('#', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val start = Regex("""(?m)^(?:\w+\s+)*class\s+${Regex.escape(type)}\b""")
        val nextClass = Regex("""(?m)^(?:\w+\s+)*class\s""")
        val found = Regex("""@Test(?:\([^)]*\))?\s+${ANNOTATIONS}fun\s+${Regex.escape(method)}\s*\(""")
        return sources.any { source ->
            val from = start.find(source)?.range?.last ?: return@any false
            val end = nextClass.find(source, from + 1)?.range?.first ?: source.length
            found.containsMatchIn(source.substring(from, end))
        }
    }
}
