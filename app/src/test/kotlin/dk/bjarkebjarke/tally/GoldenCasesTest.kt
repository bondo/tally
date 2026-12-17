package dk.bjarkebjarke.tally

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.junit.Test
import java.io.File

/** M2-75 (TESTING.md section 4, T8): the golden case lists cover every pair of values of the factors. */
class GoldenCasesTest {
    private fun factors(c: GoldenCase) =
        listOf("lang=${c.language}", "dark=${c.dark}", "font200=${c.fontScale200}", "offline=${c.offline}")

    private fun missingPairs(
        cases: List<GoldenCase>,
        factorCount: Int,
    ): List<String> {
        val values =
            listOf(
                listOf("lang=en", "lang=da"),
                listOf("dark=true", "dark=false"),
                listOf("font200=true", "font200=false"),
                listOf("offline=true", "offline=false"),
            ).take(factorCount)
        val pairs =
            values.indices.flatMap { i ->
                (i + 1 until values.size).flatMap { j -> values[i].flatMap { a -> values[j].map { b -> a to b } } }
            }
        return pairs
            .filter { (a, b) -> cases.none { c -> factors(c).let { a in it && b in it } } }
            .map { (a, b) -> "$a + $b" }
    }

    @Test
    fun theOnlineListCoversEveryPairOfTheThreeFactors() {
        missingPairs(GoldenCases.online, 3).shouldBeEmpty()
    }

    @Test
    fun theOfflineListCoversEveryPairOfTheFourFactors() {
        missingPairs(GoldenCases.withOffline, 4).shouldBeEmpty()
    }

    @Test
    fun theListsHaveSixAndSevenCases() {
        GoldenCases.online.size shouldBe 6
        GoldenCases.withOffline.size shouldBe 7
    }

    @Test
    fun noCaseIsListedTwiceAndFileNamesAreDistinct() {
        for (list in listOf(GoldenCases.online, GoldenCases.withOffline)) {
            list.distinct() shouldBe list
            list.map { it.fileName("S") }.distinct().size shouldBe list.size
        }
    }

    @Test
    fun fileNamesFollowTheScheme() {
        GoldenCase("da", dark = false, fontScale200 = true, offline = true).fileName("ListsScreen") shouldBe
            "ListsScreen_da_light_font200_offline.png"
        GoldenCase("en", dark = true, fontScale200 = false, offline = false).fileName("X") shouldBe "X_en_dark.png"
    }

    // negative cases: the checker itself must see a gap
    @Test
    fun theOfflineListWithEnglishDark200OnlineInsteadMissesPairs() {
        val wrong =
            GoldenCases.withOffline.map {
                if (it.offline &&
                    it.language == "en"
                ) {
                    it.copy(offline = false)
                } else {
                    it
                }
            }
        withClue("misses en, dark and 200 % with offline") {
            missingPairs(wrong, 4) shouldContainAll
                listOf("lang=en + offline=true", "dark=true + offline=true", "font200=true + offline=true")
        }
    }

    @Test
    fun eitherListWithoutItsNewCasesMissesPairs() {
        val oldFive = GoldenCases.online.take(5)
        missingPairs(oldFive, 3).isNotEmpty() shouldBe true
        missingPairs(GoldenCases.withOffline.filterNot { it.offline }, 4).isNotEmpty() shouldBe true
    }

    // R1-01: every screen's goldens on disk are exactly the file names of its case list.
    @Test
    fun everyScreensGoldensOnDiskAreExactlyTheCasesOfItsList() {
        val screens =
            File("src/test/screenshots")
                .list()
                .orEmpty()
                .mapNotNull {
                    Regex(
                        "([A-Za-z0-9]+)_(?:en|da)_(?:light|dark).*\\.png",
                    ).matchEntire(it)?.groupValues?.get(1)
                }.toSortedSet()
        withClue("the screens found by name") { screens.isNotEmpty() shouldBe true }
        for (screen in screens) {
            val cases = if (screen in OFFLINE_SCREENS) GoldenCases.withOffline else GoldenCases.online
            val onDisk =
                File("src/test/screenshots")
                    .list()
                    .orEmpty()
                    .filter { it.startsWith("${screen}_") }
                    .sorted()
            withClue(screen) { onDisk shouldBe cases.map { it.fileName(screen) }.sorted() }
        }
    }

    private companion object {
        val OFFLINE_SCREENS = setOf("ListsScreen", "OpenListCollection", "OpenListPlain", "OpenListEmpty")
    }
}
