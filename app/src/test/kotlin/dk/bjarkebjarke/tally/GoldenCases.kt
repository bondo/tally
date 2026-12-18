package dk.bjarkebjarke.tally

/** M2-75: one golden case of a screen: the four factors of the pairwise set (docs/TESTING.md section 4). */
data class GoldenCase(
    val language: String,
    val dark: Boolean,
    val fontScale200: Boolean,
    val offline: Boolean,
) {
    val fontScale: Float get() = if (fontScale200) 2f else 1f

    /** The golden file of [screen] for this case, e.g. `ListsScreen_da_light_font200_offline.png`. */
    fun fileName(screen: String): String =
        buildString {
            append("${screen}_$language${if (dark) "_dark" else "_light"}")
            if (fontScale200) append("_font200")
            if (offline) append("_offline")
            append(".png")
        }
}

/** M2-75: the case lists of the golden set, in one place. */
object GoldenCases {
    /** The screens that show an offline state: the Lists and open-list screens. */
    val offlineScreens = setOf("ListsScreen", "OpenListCollection", "OpenListEmpty", "OpenListPlain")

    /** Screens with no offline state: today's five and English dark at 200 %. */
    val online: List<GoldenCase> =
        listOf(
            GoldenCase("en", dark = false, fontScale200 = false, offline = false),
            GoldenCase("en", dark = true, fontScale200 = false, offline = false),
            GoldenCase("da", dark = false, fontScale200 = false, offline = false),
            GoldenCase("da", dark = true, fontScale200 = false, offline = false),
            GoldenCase("da", dark = false, fontScale200 = true, offline = false),
            GoldenCase("en", dark = true, fontScale200 = true, offline = false),
        )

    /**
     * Screens that show an offline state (the Lists and open-list screens): English dark at 200 % is taken offline,
     * and Danish light at 100 % offline is added.
     */
    val withOffline: List<GoldenCase> =
        online.map { if (it.language == "en" && it.dark && it.fontScale200) it.copy(offline = true) else it } +
            GoldenCase("da", dark = false, fontScale200 = false, offline = true)
}
