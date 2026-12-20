# Handoff: M2-80.3 read-only screens (branch m2/readonly-screens-80-3, PR #1146)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Open-list and Lists screens for a list with a newer schemaVersion (docs/tasks.toml M2-80.3, LIST-01.8).

## Done
- Tests first (b77d721), then code, strings en/da, tasks.toml M2-80.3 done (pushed).
- Goldens: 12 PNGs and `ReadOnlyScreenshotTest` were committed locally only (the pre-push golden check needs the `golden-update` label on the PR, which only the orchestrator adds). If the container was reclaimed they are lost: recreate the test from the source below, then `./gradlew :app:recordRoborazziDebug --tests '*ReadOnlyScreenshotTest'`.

## Next (in order)
1. When the PR carries the `golden-update` label: push the goldens commit (`git push`). If it is gone, recreate it from the source below.
2. Fix round of the review, if any.

## Decisions made
- No bypass of the golden-label guard (GOLDEN_UPDATE=1 not used).
- The pre-push unit run reads the working tree, so goldens must be moved out of it for a push that carries none.

## Commands to resume
```
git fetch origin m2/readonly-screens-80-3 && git checkout m2/readonly-screens-80-3
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## ReadOnlyScreenshotTest.kt (app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/)
```kotlin
package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.home.ListsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * M2-80.3 goldens of a read-only list (LIST-01.8): the open list with the update prompt and no edit control, and the
 * Lists screen with its read-only mark; light and dark in English and Danish, and Danish light at 200 % font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadOnlyScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun openEnglishLight() = open("OpenListReadOnly_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun openEnglishDark() = open("OpenListReadOnly_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun openDanishLight() = open("OpenListReadOnly_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun openDanishDark() = open("OpenListReadOnly_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun openDanishLight200() = open("OpenListReadOnly_da_light_font200.png", false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun openEnglishDark200() = open("OpenListReadOnly_en_dark_font200.png", true, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun listsEnglishDark200() = lists("ListsReadOnly_en_dark_font200.png", true, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun listsEnglishLight() = lists("ListsReadOnly_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun listsEnglishDark() = lists("ListsReadOnly_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun listsDanishLight() = lists("ListsReadOnly_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun listsDanishDark() = lists("ListsReadOnly_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun listsDanishLight200() = lists("ListsReadOnly_da_light_font200.png", false, FONT_200)

    private fun open(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) = capture(fileName, dark, fontScale) { OpenListScreenNoOps(READ_ONLY_LIST) }

    private fun lists(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) = capture(fileName, dark, fontScale) { HomeScreenNoOps(state = ListsUiState.Loaded(ROWS)) }

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float?,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides
                    Density(
                        LocalDensity.current.density,
                        fontScale ?: LocalDensity.current.fontScale,
                    ),
            ) { TallyTheme(dark) { content() } }
        }
        compose.onRoot().captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_200 = 2f
        val READ_ONLY_LIST =
            OpenListUiState.Loaded(
                "Christmas mobiles",
                ListKind.COLLECTION,
                Progress(1, 2),
                Sharing.Shared("Anna"),
                listOf(
                    ListItem("1", "Bell", true, 1984, null, "u", Instant.EPOCH, Instant.EPOCH, "u"),
                    ListItem("2", "Star", false, 1985, 2015, "u", Instant.EPOCH, Instant.EPOCH, "u"),
                ),
                onlyMissing = false,
                empty = false,
                readOnly = true,
            )
        val ROWS =
            listOf(
                ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna"), readOnly = true),
                ListRow("b", "Indkøb", Progress(2, 11), Sharing.Shared(null)),
            )
    }
}
```
