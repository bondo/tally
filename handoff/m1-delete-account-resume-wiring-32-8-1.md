# Handoff: M1-32.8.1 (branch m1/delete-account-resume-wiring-32-8-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Wire ResumeDeletion into the start (StartViewModel, TallyApp), M1-32.8.1 in docs/tasks.toml.

## Done
- Commit 8607e1c: StartViewModel (LaterGates, ResumeDeletion, FinishDeletion, transferFirst), TallyApp (finish dialogs, wireframe 38 once, Go to household), tests (StartResumeRoutingTest incl. Go to household and password toggle). `scripts/verify.sh --fast` green; the unit tests passed in the pre-push hook.

## Next (in order)
1. The goldens of the required dialogs are NOT pushed: the pre-push guard refuses new PNGs until the orchestrator puts `golden-update` on the PR (only it may). Once labelled: create the class DeleteAccountRequiredDialogsScreenshotTest in the account test package from the source below (and add its three `_da_light_font200` cases with fontScale 2f, as AccountScreenScreenshotTest does), run `scripts/screenshots.sh record` (15 PNGs `DeleteRequired{Password,Confirm,Error}_{en,da}_{light,dark}.png` and `_da_light_font200.png`), look at them, set `status = "done"` for M1-32.8.1 in docs/tasks.toml, commit and push. Tests alone fail CI's screenshot verify without the PNGs, so do not push the test file before the PNGs.
2. Run `python3 -I scripts/check_screenshots.py`, then the full `scripts/verify.sh` once (unit tests) before the final push.

## Decisions made
- Tests and fix in one commit (the tests-only commit failed the pre-commit compile), red run noted.
- Do not run two verify/gradle runs at once: it produced a spurious failure.

## Golden test source
```kotlin
package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-32.8.1 goldens of the dialogs of the start's finish of an unfinished account deletion (AUTH-04), which cannot be
 * cancelled ([DeleteAccountUiState.required]): the password prompt and the confirm without Cancel, and the error with
 * Try again and the message that the deletion finishes at the next start. Light and dark, English and Danish, and Danish light at 200 % font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeleteAccountRequiredDialogsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun passwordEnglishLight() = capture("DeleteRequiredPassword_en_light.png", false, PASSWORD)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun passwordEnglishDark() = capture("DeleteRequiredPassword_en_dark.png", true, PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun passwordDanishLight() = capture("DeleteRequiredPassword_da_light.png", false, PASSWORD)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun passwordDanishDark() = capture("DeleteRequiredPassword_da_dark.png", true, PASSWORD)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun confirmEnglishLight() = capture("DeleteRequiredConfirm_en_light.png", false, CONFIRM)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun confirmEnglishDark() = capture("DeleteRequiredConfirm_en_dark.png", true, CONFIRM)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun confirmDanishLight() = capture("DeleteRequiredConfirm_da_light.png", false, CONFIRM)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun confirmDanishDark() = capture("DeleteRequiredConfirm_da_dark.png", true, CONFIRM)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun errorEnglishLight() = capture("DeleteRequiredError_en_light.png", false, ERROR)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun errorEnglishDark() = capture("DeleteRequiredError_en_dark.png", true, ERROR)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun errorDanishLight() = capture("DeleteRequiredError_da_light.png", false, ERROR)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun errorDanishDark() = capture("DeleteRequiredError_da_dark.png", true, ERROR)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun passwordDanishLightAt200PercentFontScale() =
        capture("DeleteRequiredPassword_da_light_font200.png", false, PASSWORD, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun confirmDanishLightAt200PercentFontScale() =
        capture("DeleteRequiredConfirm_da_light_font200.png", false, CONFIRM, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun errorDanishLightAt200PercentFontScale() =
        capture("DeleteRequiredError_da_light_font200.png", false, ERROR, FONT_SCALE_200)

    private fun capture(
        fileName: String,
        dark: Boolean,
        state: DeleteAccountUiState,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) { DeleteAccountDialogs(state, DeleteAccountActions({}, {}, {}, {}, {}, {})) }
        }
        // Two roots: the host, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
        val PASSWORD = DeleteAccountUiState(step = DeleteAccountStep.Password, required = true)
        val CONFIRM = DeleteAccountUiState(step = DeleteAccountStep.Confirm, required = true)
        val ERROR =
            DeleteAccountUiState(
                error = DeleteAccountError.NeedsConnection,
                finishesAtNextStart = true,
                required = true,
            )
    }
}
```
