package dk.bjarkebjarke.tally

/** One row of the coverage list in :app androidTest: a screen, its root test tag, the emulator test that opens it. */
data class CoverageEntry(
    val screen: String,
    val tag: String,
    val test: String,
)

/** A root with no emulator test yet, and the reason (at least three words of letters): the check verifies both. */
data class ScreenExclusion(
    val screen: String,
    val reason: String,
)

/** The app's roots: their names, the tags each uses, and the names two files both declare. */
data class AppRoots(
    val screens: Set<String>,
    val tags: Map<String, Set<String>>,
    val sharedNames: Set<String>,
)

/**
 * M2-59 (F12): every screen and dialog root has an emulator test that opens it, judged on sources. A root is a
 * composable named *Screen, *Dialog, *Dialogs or *Sheet that is not private, or a private *Dialog (M2-59.1). An
 * entry's tag is a constant that a `testTag(...)` in the screen's own file uses.
 */
object ScreenCoverageCheck {
    private const val ANNOTATIONS = """(?:@\w+(?:\([^)]*\))?\s+)*"""
    private val screen =
        Regex(
            """@Composable\s+$ANNOTATIONS(?:(?:internal|public)\s+)?fun\s+(\w+(?:Screen|Dialog|Dialogs|Sheet))\s*\(""",
        )
    private val privateDialog = Regex("""@Composable\s+${ANNOTATIONS}private\s+fun\s+(\w+Dialog)\s*\(""")
    private val exclusion = Regex("""ScreenNotCovered\(\s*"([^"]+)",\s*"([^"]*)",?\s*\)""")
    private val constant = Regex("""const\s+val\s+(\w+)\s*=\s*"([^"]*)"""")
    private val testTag = Regex("""testTag\(([^)]*)\)""")
    private val constantName = Regex("""[A-Z][A-Z0-9_]*""")
    private val entry = Regex("""ScreenCoverage\(\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)",?\s*\)""")

    fun screens(sources: Collection<String>): Set<String> = sources.flatMap { roots(it) }.toSet()

    private fun roots(source: String): List<String> =
        (screen.findAll(source) + privateDialog.findAll(source)).map { it.groupValues[1] }.toList()

    /** Root names that two files both declare: an entry cannot tell them apart, so one is renamed. */
    fun sharedNames(sources: Collection<String>): Set<String> =
        sources
            .flatMap { roots(it).distinct() }
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys

    fun appRoots(sources: Collection<String>) = AppRoots(screens(sources), tags(sources), sharedNames(sources))

    fun exclusions(listSource: String): List<ScreenExclusion> =
        exclusion.findAll(listSource).map { ScreenExclusion(it.groupValues[1], it.groupValues[2]) }.toList()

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
                roots(s).map { it to used }
            }.toMap()
    }

    fun entries(listSource: String): List<CoverageEntry> =
        entry
            .findAll(
                listSource,
            ).map { CoverageEntry(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
            .toList()

    /** What is wrong with [entries] against the app's [screens] and [tags] and the emulator tests in [testSources]. */
    fun problems(
        app: AppRoots,
        entries: List<CoverageEntry>,
        testSources: Collection<String>,
        exclusions: List<ScreenExclusion> = emptyList(),
    ): List<String> {
        val (screens, tags, sharedNames) = app
        val listed = entries.map { it.screen }.toSet()
        val excluded = exclusions.map { it.screen }.toSet()
        val missing =
            (screens - listed - excluded).sorted().map { "$it: no entry in the coverage list" }
        val shared = sharedNames.sorted().map { "$it: two files declare a root of this name, rename one" }
        val excludedWrong =
            exclusions.flatMap { x ->
                buildList {
                    if (x.screen !in screens) add("${x.screen}: excluded, but no such screen or dialog root in the app")
                    if (x.screen in listed) add("${x.screen}: both excluded and listed")
                    if (x.reason.split(' ').count { w -> w.isNotEmpty() && w.all(Char::isLetter) } < 3) {
                        add("${x.screen}: the reason needs at least three words of letters")
                    }
                }
            }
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
        return missing + shared + excludedWrong + twice + each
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
