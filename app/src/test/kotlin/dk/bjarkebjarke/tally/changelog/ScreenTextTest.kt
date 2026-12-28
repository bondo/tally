package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// trace: M3-24.5.4 LIST-08.6 LIST-08.7 LIST-08.9 LIST-08.10 LIST-08.12

private const val EN = "en-rGB"
private const val DA = "da-rDK"

private val zone = ZoneId.of("Europe/Copenhagen")
private val today = LocalDate.of(2026, 12, 10)
private val shared = LocalDate.of(2026, 12, 1)
private val started = LocalDate.of(2026, 11, 20)

private val ends =
    listOf(
        LogEnd.SinceShare(shared),
        LogEnd.SinceStart(started),
        LogEnd.SinceStart(null),
        LogEnd.More(null),
        LogEnd.More(Instant.parse("2026-12-03T14:05:00+01:00")),
    )

private val emptyLog = LogText(emptyList(), LogEnd.SinceStart(null))
private val oneRow = LogText(listOf(LogRow.OnlyYou(shared)), LogEnd.SinceStart(null))
private val onlyMoves = LogText(emptyList(), LogEnd.More(null))

/** M3-24.5.4: the texts of the screen of the log of changes around its lines (flow.md 5.2), in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class ScreenTextTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>()

    private fun <T> said(
        hours: String = "24",
        texts: @Composable () -> T,
    ): T {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, hours)
        val said = mutableListOf<T>()
        compose.setContent {
            val now = texts()
            SideEffect { said += now }
        }
        compose.waitForIdle()
        return said.last()
    }

    @Test
    @Config(qualifiers = EN)
    fun labelsInEnglish() {
        said { logLabels() } shouldBe LogLabels("Changes", "Show older", "Try again")
    }

    @Test
    @Config(qualifiers = DA)
    fun labelsInDanish() {
        said { logLabels() } shouldBe LogLabels("Ændringer", "Vis ældre", "Prøv igen")
    }

    @Test
    @Config(qualifiers = EN)
    fun theEndInEnglish() {
        val older = "Changes made in an older version of Tally can be missing."
        said { ends.map { endTexts(it) } } shouldBe
            listOf(
                listOf("The list was shared on 1 December 2026. You see only changes made since then.", older),
                listOf("The log starts on 20 November 2026. Nothing older was recorded.", older),
                listOf(older),
                emptyList(),
                emptyList(),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun theEndInDanish() {
        val older = "Ændringer, der er lavet i en ældre version af Tally, kan mangle."
        said { ends.map { endTexts(it) } } shouldBe
            listOf(
                listOf("Listen blev delt 1. december 2026. Du ser kun ændringer, der er lavet siden.", older),
                listOf("Loggen begynder 20. november 2026. Der er ikke registreret noget ældre.", older),
                listOf(older),
                emptyList(),
                emptyList(),
            )
    }

    private fun lookedBack(hours: String = "24") =
        said(hours) {
            listOf(
                "2026-12-03T14:05:00+01:00",
                "2025-12-03T14:05:00+01:00",
                // 00:30 in Copenhagen: the day is the phone's.
                "2026-12-02T23:30:00Z",
            ).map { lookedBackText(LogEnd.More(Instant.parse(it)), today, zone) } +
                lookedBackText(LogEnd.More(null), today, zone)
        }

    @Test
    @Config(qualifiers = EN)
    fun howFarBackItHasLookedInEnglish() {
        lookedBack() shouldBe
            listOf(
                "No changes to show back to 3 December, 14:05.",
                "No changes to show back to 3 December 2025, 14:05.",
                "No changes to show back to 3 December, 00:30.",
                null,
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun howFarBackItHasLookedInDanish() {
        lookedBack() shouldBe
            listOf(
                "Ingen ændringer at vise tilbage til 3. december kl. 14.05.",
                "Ingen ændringer at vise tilbage til 3. december 2025 kl. 14.05.",
                "Ingen ændringer at vise tilbage til 3. december kl. 00.30.",
                null,
            )
    }

    @Test
    @Config(qualifiers = EN)
    fun howFarBackItHasLookedOnATwelveHourPhone() {
        lookedBack(hours = "12").first() shouldBe "No changes to show back to 3 December, 2:05\u202Fpm."
    }

    @Test
    @Config(qualifiers = EN)
    fun theCreatorsDividerInEnglish() {
        said { onlyYouText(LogRow.OnlyYou(shared)) } shouldBe
            "Only you can see the changes below. They were made before the list was shared on 1 December 2026."
    }

    @Test
    @Config(qualifiers = DA)
    fun theCreatorsDividerInDanish() {
        said { onlyYouText(LogRow.OnlyYou(shared)) } shouldBe
            "Kun du kan se ændringerne herunder. De er lavet, før listen blev delt 1. december 2026."
    }

    private fun states() =
        said {
            listOf(
                ChangeLogUiState.NotOnPhone,
                ChangeLogUiState.Failed(offline = false, retrying = false),
                ChangeLogUiState.Shown(emptyLog),
                // Lines, or moves only so far: no empty state.
                ChangeLogUiState.Shown(oneRow),
                ChangeLogUiState.Shown(onlyMoves),
                ChangeLogUiState.Loading,
                ChangeLogUiState.ListLost,
                // Empty for a member since the share: the same texts, with the share's sentence under them.
                ChangeLogUiState.Shown(LogText(emptyList(), LogEnd.SinceShare(shared))),
            ).map { stateText(it) }
        }

    @Test
    @Config(qualifiers = EN)
    fun theScreensWithoutLinesInEnglish() {
        states() shouldBe
            listOf(
                StateText(
                    body =
                        "The changes of this list are not on this phone yet. Loading them needs a connection.",
                ),
                StateText(title = "Could not read the changes", retry = true),
                StateText(
                    title = "No changes recorded yet",
                    body = "Here you will see what is added, renamed, ticked or removed, who did it and when.",
                ),
                null,
                null,
                null,
                null,
                StateText(
                    title = "No changes recorded yet",
                    body = "Here you will see what is added, renamed, ticked or removed, who did it and when.",
                ),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun theScreensWithoutLinesInDanish() {
        states() shouldBe
            listOf(
                StateText(
                    body =
                        "Listens ændringer er ikke hentet til denne telefon endnu. Det kræver internetforbindelse.",
                ),
                StateText(title = "Kunne ikke hente ændringerne", retry = true),
                StateText(
                    title = "Ingen ændringer registreret endnu",
                    body =
                        "Her kan du se, hvad der bliver tilføjet, omdøbt, får flueben eller bliver fjernet, " +
                            "hvem der gjorde det og hvornår.",
                ),
                null,
                null,
                null,
                null,
                StateText(
                    title = "Ingen ændringer registreret endnu",
                    body =
                        "Her kan du se, hvad der bliver tilføjet, omdøbt, får flueben eller bliver fjernet, " +
                            "hvem der gjorde det og hvornår.",
                ),
            )
    }

    private fun barsAndMessages() =
        said {
            val shown =
                listOf(
                    ChangeLogUiState.Shown(oneRow),
                    ChangeLogUiState.Shown(oneRow, offline = true),
                    ChangeLogUiState.Shown(oneRow, unread = true),
                )
            shown.map { offlineBarText(it) } + shown.map { noticeText(it) } +
                OlderProblem.entries.map { problemText(it) }
        }

    @Test
    @Config(qualifiers = EN)
    fun theBarTheNoticeAndTheMessagesInEnglish() {
        barsAndMessages() shouldBe
            listOf(
                null,
                "Offline: some changes may be missing",
                null,
                null,
                null,
                "Some changes could not be loaded",
                "This needs a connection",
                "Could not read older changes. Try again.",
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun theBarTheNoticeAndTheMessagesInDanish() {
        barsAndMessages() shouldBe
            listOf(
                null,
                "Offline: nogle ændringer kan mangle",
                null,
                null,
                null,
                "Nogle ændringer kunne ikke hentes",
                "Det kræver internetforbindelse",
                "Kunne ikke hente ældre ændringer. Prøv igen.",
            )
    }
}
