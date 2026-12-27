package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.Who
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M3-24.5.3 LIST-08.3 LIST-08.5 LIST-08.8

private const val EN = "en-rGB"
private const val DA = "da-rDK"

private val names = mapOf("anna" to "Anna")
private val whos = listOf(Who.Me, Who.Member("anna"), Who.Nobody)

private fun item(name: String) = ItemValues(ItemFields(name, null, null), have = false, createdAt = null)

private fun whatOf(
    kind: RunKind,
    name: String,
) = when (kind) {
    RunKind.Ticked -> LineWhat.Checked(name, have = true)
    RunKind.Unticked -> LineWhat.Checked(name, have = false)
    RunKind.Added -> LineWhat.Added(item(name))
    RunKind.Removed -> LineWhat.Removed(name)
}

private val items = listOf("Milk", "Bread", "Eggs", "Rice", "Tea")

/** A run of [size] lines, newest first. */
private fun run(
    size: Int,
    kind: RunKind = RunKind.Ticked,
    who: Who = Who.Me,
    complete: Boolean = true,
) = LogRow.Run(
    who,
    kind,
    List(size) { n ->
        LogLine("log", "entry$n", null, null, whatOf(kind, items.getOrElse(n) { "Item $n" }))
    },
    complete,
)

/** M3-24.5.3: many in a row in the log (flow.md 5.2), in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class RunTextTest {
    @get:Rule
    val compose = createComposeRule()

    private fun <T> said(texts: @Composable () -> T): T {
        val said = mutableListOf<T>()
        compose.setContent {
            val now = texts()
            SideEffect { said += now }
        }
        compose.waitForIdle()
        return said.last()
    }

    private fun whats(complete: Boolean) =
        said {
            RunKind.entries.map { kind ->
                whos.map { runText(run(12, kind, it, complete), names).what }
            }
        }

    @Test
    @Config(qualifiers = EN)
    fun manyInARowInEnglish() {
        whats(complete = true) shouldBe
            listOf(
                listOf("You ticked 12 items", "Anna ticked 12 items", "12 items were ticked"),
                listOf("You unticked 12 items", "Anna unticked 12 items", "12 items were unticked"),
                listOf("You added 12 items", "Anna added 12 items", "12 items were added"),
                listOf("You removed 12 items", "Anna removed 12 items", "12 items were removed"),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun manyInARowInDanish() {
        whats(complete = true) shouldBe
            listOf(
                listOf(
                    "Du satte flueben ved 12 ting",
                    "Anna satte flueben ved 12 ting",
                    "Der blev sat flueben ved 12 ting",
                ),
                listOf(
                    "Du fjernede fluebenet ved 12 ting",
                    "Anna fjernede fluebenet ved 12 ting",
                    "Fluebenet blev fjernet ved 12 ting",
                ),
                listOf("Du tilføjede 12 ting", "Anna tilføjede 12 ting", "12 ting blev tilføjet"),
                listOf("Du fjernede 12 ting", "Anna fjernede 12 ting", "12 ting blev fjernet"),
            )
    }

    @Test
    @Config(qualifiers = EN)
    fun severalInEnglishWhenNotAllAreLoaded() {
        whats(complete = false) shouldBe
            listOf(
                listOf("You ticked several items", "Anna ticked several items", "Several items were ticked"),
                listOf("You unticked several items", "Anna unticked several items", "Several items were unticked"),
                listOf("You added several items", "Anna added several items", "Several items were added"),
                listOf("You removed several items", "Anna removed several items", "Several items were removed"),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun severalInDanishWhenNotAllAreLoaded() {
        whats(complete = false) shouldBe
            listOf(
                listOf(
                    "Du satte flueben ved flere ting",
                    "Anna satte flueben ved flere ting",
                    "Der blev sat flueben ved flere ting",
                ),
                listOf(
                    "Du fjernede fluebenet ved flere ting",
                    "Anna fjernede fluebenet ved flere ting",
                    "Fluebenet blev fjernet ved flere ting",
                ),
                listOf("Du tilføjede flere ting", "Anna tilføjede flere ting", "Flere ting blev tilføjet"),
                listOf("Du fjernede flere ting", "Anna fjernede flere ting", "Flere ting blev fjernet"),
            )
    }

    private fun threeNames() =
        said {
            listOf(
                run(3),
                run(3, complete = false),
                run(4),
                run(12),
                run(4, complete = false),
            ).map { runText(it, names).names } +
                RunKind.entries.map { runText(run(3, it), names).names }
        }

    @Test
    @Config(qualifiers = EN)
    fun theThreeNewestNamesInEnglish() {
        val three = "“Milk”, “Bread”, “Eggs”"
        threeNames() shouldBe
            listOf(three, three, "$three and 1 more", "$three and 9 more", "$three and more") + List(4) { three }
    }

    @Test
    @Config(qualifiers = DA)
    fun theThreeNewestNamesInDanish() {
        val three = "»Milk«, »Bread«, »Eggs«"
        threeNames() shouldBe
            listOf(three, three, "$three og 1 til", "$three og 9 til", "$three og flere") + List(4) { three }
    }

    @Test
    @Config(qualifiers = EN)
    fun aMemberWithoutANameIsNotNamed() {
        said {
            listOf(true, false).map { runText(run(3, who = Who.Member("gone"), complete = it), names).what }
        } shouldBe listOf("3 items were ticked", "Several items were ticked")
    }
}
