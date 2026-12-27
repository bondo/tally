package dk.bjarkebjarke.tally.changelog

import android.content.res.Configuration
import android.os.LocaleList
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.StepMark
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.domain.list.YearChange
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

// trace: M3-24.5.1 LIST-08.1 LIST-08.3 LIST-08.4 LIST-08.8

private const val EN = "en-rGB"
private const val DA = "da-rDK"

private val zone = ZoneId.of("Europe/Copenhagen")
private val names = mapOf("anna" to "Anna")
private val whos = listOf(Who.Me, Who.Member("anna"), Who.Nobody)

private fun at(time: String): Instant = Instant.parse("2026-12-10T$time:00+01:00")

private fun line(
    what: LineWhat,
    at: Instant? = at("08:40"),
    mark: StepMark? = null,
) = LogLine("log", "entry", at, mark, what)

private fun item(
    name: String,
    release: Int? = null,
    reRelease: Int? = null,
    have: Boolean = false,
) = ItemValues(ItemFields(name, release, reRelease), have, createdAt = null)

private val whats =
    listOf(
        LineWhat.Added(item("Milk")),
        LineWhat.PutBack(item("Milk", 1989, have = true)),
        LineWhat.Removed("Milk"),
        LineWhat.Checked("Milk", have = true),
        LineWhat.Checked("Milk", have = false),
        LineWhat.Renamed("Milk", "Oat milk", null, null),
        LineWhat.Changed("Heart", null, null),
        LineWhat.Changed(null, null, null),
        LineWhat.ListRenamed("Food", "Shopping"),
    )

/** M3-24.5.1: the texts of one line of the log (flow.md 5.2), in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class LineTextTest {
    @get:Rule
    val compose = createComposeRule()

    private fun <T> said(
        hours: String = "24",
        texts: @Composable () -> T,
    ): T {
        Settings.System.putString(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.System.TIME_12_24,
            hours,
        )
        val said = mutableListOf<T>()
        compose.setContent {
            val now = texts()
            SideEffect { said += now }
        }
        compose.waitForIdle()
        return said.last()
    }

    private fun lines() = said { whats.map { what -> whos.map { lineText(it, line(what), names, zone).what } } }

    @Test
    @Config(qualifiers = EN)
    fun everyLineInEnglish() {
        lines() shouldBe
            listOf(
                listOf("You added “Milk”", "Anna added “Milk”", "“Milk” was added"),
                listOf("You put “Milk” back", "Anna put “Milk” back", "“Milk” was put back"),
                listOf("You removed “Milk”", "Anna removed “Milk”", "“Milk” was removed"),
                listOf("You ticked “Milk”", "Anna ticked “Milk”", "“Milk” was ticked"),
                listOf("You unticked “Milk”", "Anna unticked “Milk”", "“Milk” was unticked"),
                listOf(
                    "You renamed “Milk” to “Oat milk”",
                    "Anna renamed “Milk” to “Oat milk”",
                    "“Milk” was renamed to “Oat milk”",
                ),
                listOf("You changed “Heart”", "Anna changed “Heart”", "“Heart” was changed"),
                listOf(
                    "You changed something in the list",
                    "Anna changed something in the list",
                    "Something in the list was changed",
                ),
                listOf(
                    "You renamed the list from “Food” to “Shopping”",
                    "Anna renamed the list from “Food” to “Shopping”",
                    "The list was renamed from “Food” to “Shopping”",
                ),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun everyLineInDanish() {
        lines() shouldBe
            listOf(
                listOf("Du tilføjede »Milk«", "Anna tilføjede »Milk«", "»Milk« blev tilføjet"),
                listOf("Du lagde »Milk« tilbage", "Anna lagde »Milk« tilbage", "»Milk« blev lagt tilbage"),
                listOf("Du fjernede »Milk«", "Anna fjernede »Milk«", "»Milk« blev fjernet"),
                listOf(
                    "Du satte flueben ved »Milk«",
                    "Anna satte flueben ved »Milk«",
                    "Der blev sat flueben ved »Milk«",
                ),
                listOf(
                    "Du fjernede fluebenet ved »Milk«",
                    "Anna fjernede fluebenet ved »Milk«",
                    "Fluebenet ved »Milk« blev fjernet",
                ),
                listOf(
                    "Du omdøbte »Milk« til »Oat milk«",
                    "Anna omdøbte »Milk« til »Oat milk«",
                    "»Milk« blev omdøbt til »Oat milk«",
                ),
                listOf("Du ændrede »Heart«", "Anna ændrede »Heart«", "»Heart« blev ændret"),
                listOf("Du ændrede noget på listen", "Anna ændrede noget på listen", "Noget på listen blev ændret"),
                listOf(
                    "Du omdøbte listen fra »Food« til »Shopping«",
                    "Anna omdøbte listen fra »Food« til »Shopping«",
                    "Listen blev omdøbt fra »Food« til »Shopping«",
                ),
            )
    }

    private fun underTheLines() =
        said {
            listOf(
                line(LineWhat.Changed("Heart", YearChange(1968, 1986), YearChange(null, 2021))),
                line(LineWhat.Renamed("a", "b", YearChange(null, 1986), YearChange(2015, 2016))),
                line(LineWhat.Changed("Heart", YearChange(1991, null), YearChange(2021, null))),
                line(LineWhat.Added(item("Star", 1985, 2015, have = true))),
                line(whats[0], at = null),
                line(whats[1], mark = StepMark.Undo),
                line(whats[2], mark = StepMark.Redo),
            ).map { lineText(Who.Me, it, names, zone) }
                .map { (it.details + listOfNotNull(it.time, it.mark)).joinToString(" | ") }
        }

    @Test
    @Config(qualifiers = EN)
    fun underTheLinesInEnglish() {
        underTheLines() shouldBe
            listOf(
                "Release year changed from 1968 to 1986 | Re-release year set to 2021 | 08:40",
                "Release year set to 1986 | Re-release year changed from 2015 to 2016 | 08:40",
                "Release year 1991 removed | Re-release year 2021 removed | 08:40",
                "Release year 1985 | Re-released 2015 | Ticked | 08:40",
                "",
                "08:40 | With Undo",
                "08:40 | With Redo",
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun underTheLinesInDanish() {
        underTheLines() shouldBe
            listOf(
                "Udgivelsesår ændret fra 1968 til 1986 | Genudgivelsesår sat til 2021 | 08.40",
                "Udgivelsesår sat til 1986 | Genudgivelsesår ændret fra 2015 til 2016 | 08.40",
                "Udgivelsesår 1991 fjernet | Genudgivelsesår 2021 fjernet | 08.40",
                "Udgivelsesår 1985 | Genudgivet 2015 | Flueben sat | 08.40",
                "",
                "08.40 | Med Fortryd",
                "08.40 | Med Gentag",
            )
    }

    @Test
    @Config(qualifiers = "ja-rJP")
    fun timesAreInTheLanguageOfTheTextsAndAMemberWithoutANameIsNotNamed() {
        said(hours = "12") {
            val english = lineText(Who.Member("gone"), line(whats[0]), names, zone)
            val texts = mutableListOf(english.what, english.time)
            for (languages in listOf("ja-JP,da-DK", "kl-GL,da-DK")) {
                val phone = Configuration(LocalConfiguration.current)
                phone.setLocales(LocaleList.forLanguageTags(languages))
                // Android puts the language it takes the texts from first.
                val chosen =
                    LocalContext.current
                        .createConfigurationContext(phone)
                        .resources.configuration
                CompositionLocalProvider(LocalConfiguration provides chosen) {
                    texts += lineText(Who.Me, line(whats[0]), names, zone).time
                }
            }
            texts
        } shouldBe listOf("“Milk” was added", "8:40 AM", "8:40 AM", "8.40\u202FAM")
    }
}
