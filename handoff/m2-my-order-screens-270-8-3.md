# Handoff: M2-270.8.3 (branch m2/my-order-screens-270-8-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Sort order title stays one word, its goldens and the approved marks (docs/milestones/M2.md section 9).

## Done
- Code, tests, approved marks, task status; `scripts/verify.sh --fast` passed (825 s); self-review fixed.

## Next (in order)
1. Record the goldens and commit them last, golden files only; the pre-push guard refuses until `golden-update` is on the PR.

## Commands to resume
```
git fetch origin m2/my-order-screens-270-8-3 && git checkout m2/my-order-screens-270-8-3
scripts/install-hooks.sh
scripts/screenshots.sh record
```

## Facts that save time
- Screenshot test: `SortOrderDialogScreenshotTest`. Expected new files in app/src/test/screenshots:
  SortOrder_{en,da}_{light,dark}.png, SortOrder_da_light_font200.png, SortOrder_en_dark_font200.png. No other golden should change.
- `MyOrderTest` (androidTest) has not run locally (no emulator).
- A KSP "Number of loaded files in snapshots differs" error: rerun with `--no-build-cache`.
