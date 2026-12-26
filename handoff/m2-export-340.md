# Handoff: M2-340, PR #1687 (branch m2/export-340)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
`docs/tasks.toml` M2-340: the "Reading your lists…" dialog of an export can be cancelled.

## Done
- The task and the round 1 fixes: R1-01 (5d550f2, 8b223b9), R1-03 (test), R1-02 (golden tests in `ExportDialogScreenshotTest`).

## Next (in order)
1. Record the goldens and commit them last, in one commit of golden files only.
2. The pre-push guard refuses that push until the orchestrator adds `golden-update`: report blocked and wait for the push step.

## Decisions made
- UI task: `scripts/verify.sh --fast` replaces the full run (owner decision 7541673061).

## Open findings
- R1-02, minor, open until the goldens are pushed.

## Commands to resume
```
git fetch origin m2/export-340 && git checkout m2/export-340
scripts/install-hooks.sh
scripts/screenshots.sh record
```
Expected new files, all in `app/src/test/screenshots/`, and no other change: `ExportReading_` + `en_light`, `en_dark`, `da_light`,
`da_dark`, `da_light_font200`, `en_dark_font200` (`.png`). Tests: `ExportDialogScreenshotTest`, the `reading*` cases.

## Facts that save time
- "Number of loaded files in snapshots differs" from Gradle: `./gradlew --stop`, then delete the KSP cache folder under the build folder of `app`.

## Waiting on the owner
- none
