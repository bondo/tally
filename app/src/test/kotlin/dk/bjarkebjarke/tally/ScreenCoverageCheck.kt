package dk.bjarkebjarke.tally

/** One row of the coverage list in :app androidTest: a screen, its root test tag, the emulator test that opens it. */
data class CoverageEntry(
    val screen: String,
    val tag: String,
    val test: String,
)

/**
 * M2-59 (owner decision 7576375018, F12): every screen and dialog root has an emulator test that opens it. It reads
 * sources, as the emulator tests are not on the JVM's classpath. A root is a composable that is not private and whose
 * name ends in Screen, Dialog, Dialogs or Sheet (private ones are parts of a root); a tag is a constant that a
 * `testTag(...)` of the app's sources uses.
 */
object ScreenCoverageCheck {
    private val screen =
        Regex("""@Composable\s+(?:(?:internal|public)\s+)?fun\s+(\w+(?:Screen|Dialog|Dialogs|Sheet))\s*\(""")
    private val constant = Regex("""const\s+val\s+(\w+)\s*=\s*"([^"]*)"""")
    private val testTag = Regex("""testTag\(([^)]*)\)""")
    private val constantName = Regex("""[A-Z][A-Z0-9_]*""")
    private val entry = Regex("""ScreenCoverage\(\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)",?\s*\)""")

    fun screens(sources: Collection<String>): Set<String> =
        sources.flatMap { source -> screen.findAll(source).map { it.groupValues[1] } }.toSet()

    fun tags(sources: Collection<String>): Map<String, Set<String>> {
        val values = sources.flatMap { s -> constant.findAll(s).map { it.groupValues[1] to it.groupValues[2] } }.toMap()
        val used =
            sources.flatMap { s ->
                testTag.findAll(s).flatMap { call -> constantName.findAll(call.groupValues[1]).map { it.value } }
            }
        val all = used.mapNotNull { values[it] }.toSet()
        return screens(sources).associateWith { all }
    }

    fun entries(listSource: String): List<CoverageEntry> =
        entry
            .findAll(
                listSource,
            ).map { CoverageEntry(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
            .toList()

    /** What is wrong with [entries] against the app's [screens] and [tags] and the emulator tests in [testSources]. */
    fun problems(
        screens: Set<String>,
        tags: Map<String, Set<String>>,
        entries: List<CoverageEntry>,
        testSources: Collection<String>,
    ): List<String> {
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
                    if (e.tag !in tags.values.flatten()) add("${e.screen}: tag \"${e.tag}\" is used by no screen")
                    if (!testExists(e.test, testSources)) add("${e.screen}: test ${e.test} does not exist")
                }
            }
        return missing + twice + each
    }

    private fun testExists(
        test: String,
        sources: Collection<String>,
    ): Boolean {
        val (type, method) = test.split('#', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val found = Regex("""class\s+${Regex.escape(type)}\b[\s\S]*?@Test\s+fun\s+${Regex.escape(method)}\s*\(""")
        return sources.any { found.containsMatchIn(it) }
    }
}
