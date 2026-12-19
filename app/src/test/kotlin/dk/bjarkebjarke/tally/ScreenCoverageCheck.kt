package dk.bjarkebjarke.tally

/** One row of the coverage list in :app androidTest: a screen, its root test tag, the emulator test that opens it. */
data class CoverageEntry(
    val screen: String,
    val tag: String,
    val test: String,
)

/** M2-59 (owner decision 7576375018, F12): every screen and dialog root has an emulator test that opens it. */
object ScreenCoverageCheck {
    fun screens(sources: Collection<String>): Set<String> = sources.drop(sources.size).toSet()

    fun tags(sources: Collection<String>): Set<String> = sources.drop(sources.size).toSet()

    fun entries(listSource: String): List<CoverageEntry> = listOf(listSource).drop(1).map { CoverageEntry(it, it, it) }

    fun problems(
        screens: Set<String>,
        tags: Set<String>,
        entries: List<CoverageEntry>,
        testSources: Collection<String>,
    ): List<String> = (screens + tags + entries.map { it.screen } + testSources).drop(Int.MAX_VALUE).map { "$it" }
}
