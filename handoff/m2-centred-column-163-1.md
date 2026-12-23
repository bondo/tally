# Handoff: M2-163.1 (branch m2/centred-column-163-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-163.1 (docs/tasks.toml, #869): content is a centred column on wide windows, no two-pane layout (owner choice, #1088 comment 7972565311 item 2).

## Blocked on
M2-200 (branch m2/guard-only-call-200, its own tooling PR): the focused-test pattern of `scripts/guards.sh` matches the Compose
insets function `only` in production code. Orchestrator #200 (session_013srDQiqXutSpuRoziBBnCA) chose "narrow the guard first; keep
the plain call, no rewrite" and will send a message when M2-200 is on `main`.

## Done
- The tests: commit 00997d2 adds `app/src/test/kotlin/dk/bjarkebjarke/tally/ContentColumnTest.kt` (8 cases; 6 failed and the 2
  compact ones passed before the change). The commit after it reverts it, so that the pushed tree holds no failing test.
- The implementation below passed all 8 cases, `spotlessApply` and `:app:detekt` locally. It is not committed.
- `scripts/verify.sh --fast` has no complete run: `guards` failed on the line above, and a 590 s limit cut the run (run it in the background).

## Next (in order)
1. `git merge origin/main` once M2-200 is on it.
2. Bring the tests back: `git revert --no-edit <the revert commit>` (or `git show 00997d2:<test file>`), then commit them together with step 3.
3. Add the missing file `app/src/main/kotlin/dk/bjarkebjarke/tally/ContentColumn.kt`:
   - `private val ContentMaxWidth = 600.dp`. KDoc: owner choice on #1088; the upper bound of the compact window size class, so a compact
     window uses its whole width; close to Material's dialog (560 dp) and bottom sheet (640 dp) caps.
   - `fun Modifier.contentWidth() = widthIn(max = ContentMaxWidth).fillMaxWidth()`, for content in its own window (the item sheet).
   - `@Composable fun AppSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit)`: a `Surface` with
     `modifier.fillMaxSize().semantics { testTagsAsResourceId = true }` (move the M2-42 comment here from TallyApp.kt); in it a `Box`
     with `contentAlignment = Alignment.TopCenter` and window insets padding of `WindowInsets.safeDrawing`, limited by its `only`
     function to `WindowInsetsSides.Horizontal`; in that a `Box(Modifier.contentWidth().fillMaxHeight(), propagateMinConstraints = true)`
     around `content()`. KDoc: the one place the width is decided; side insets are taken here so a Scaffold does not pad again; the
     layout does not branch on size, so state survives a size change.
   - A private preview `TallyTheme { AppSurface { UpdateScreen() } }` with `@Preview(locale = "da", widthDp = 840)`,
     `@PreviewLightDark`, `@PreviewFontScale`.
4. `TallyApp.kt`: replace the `Surface(...)` line and its M2-42 comment inside `TallyTheme` with `AppSurface(modifier) {`; drop the
   imports that become unused (`fillMaxSize`, `Surface`, `testTagsAsResourceId`, and `semantics` if unused).
5. `openlist/ItemSheet.kt`: the sheet `Surface` takes `.contentWidth()` instead of `.fillMaxWidth()`; import `dk.bjarkebjarke.tally.contentWidth`.
6. `docs/ANDROID-BEST-PRACTICES.md` section 10, adaptive row: replace the open-deviation note with "review. One centred column
   (`AppSurface`, M2-163.1; owner choice on #1088): content is at most 600dp wide, the compact class's upper bound, with no two-pane layout".
7. `docs/tasks.toml`: M2-163.1 `status = "done"`; delete this file.
8. `scripts/verify.sh --fast` (record its time), verifier subagent (agents/prompts/implementer.md), push, open the draft PR, WORKER-RESULT.

## Decisions made
- 600 dp (implementer; the owner left the width to the implementer, from Material guidance). Confirm against a Material source for the PR body.
- No new goldens: compact rendering is unchanged, the wide layout is asserted by bounds.
- No window-size-class dependency: a width cap gives the same result at the compact breakpoint.
