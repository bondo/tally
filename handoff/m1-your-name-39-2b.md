# Handoff: M1-39.2 part B, name step screen (branch m1/your-name-39-2b)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-39.2 is split in three (orchestrator decision 7439303612, §7.1). A (NameStepViewModel) merged as #613. B is this
branch: NameStepScreen (wireframe 42, AUTH-12), its two new strings (en/da) and NameStepScreenTest. C follows after B
merges: wiring and routing tests, and C marks M1-39.2 done in docs/tasks.toml.

## Done
- 334d197 failing NameStepScreenTest, then 7c67ef7 the screen and strings (284 counted lines).
- The whole task's code, finished and green, sits on branch `m1/your-name-39-2` (do not push to it); B and C copy
  their files from there with `git checkout m1/your-name-39-2 -- <path>`.

## Next (in order)
1. B's review rounds. Goldens: once the orchestrator adds `golden-update` after a round finds them intended, add
   a new NameStepScreenScreenshotTest next to NameStepScreenTest (copy UpdateScreenScreenshotTest's
   pattern: en/da light/dark + da light 200 %, states: Google-prefilled and the "Enter your name" error), record with
   `scripts/screenshots.sh record`, commit test and PNGs together, push.
2. After B merges, C on `m1/your-name-39-2c` from main: from `m1/your-name-39-2` take TallyApp.kt's `enterName` slot
   (placeholder removed), MainActivity wiring, GateModule's FirestoreNameState binding, AppGraphTest (binding test, the
   stand-in check replaced), NameStepRoutingTest; set M1-39.2 `status = "done"` (and its `pr`). Never take
   NameStepScreen.kt from that branch: its route's Unit `remember` fails lint; main has B's fixed one (dd72770).

## Decisions made
- Without a Google name the note is create account's "Your household sees this name. Your email is never shown."
  (round 1 of #613 found this right, AUTH-12 line 3).
- The offline Loading case (no cached users doc) is the orchestrator's follow-up issue, not a task row here.
- The route calls `opened()` in `remember(viewModel)` before collecting, so another account's first frame is right.

## Open findings
- none on B yet.

## Commands to resume
```
git fetch origin m1/your-name-39-2b && git checkout m1/your-name-39-2b
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Run Gradle with output to a scratchpad file and wait with an until-loop.
- `git fetch origin main` before a push, or the pre-push golden guard diffs against a stale origin/main.
- Gitleaks is not installed in this container and the binary download is refused; the orchestrator scans branches.
- Results go to the orchestrator session named in its latest message (now session_013srDQk7pihvKoSa1kC7DN4).

## Waiting on the owner
- none
