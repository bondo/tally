# Handoff: M3-24.2 (branch m3/log-merge-domain-24-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Row M3-24.2 (docs/tasks.toml; docs/milestones/M3.md H19, H20): several logs of a list in one order, a page at a time.

## Done
- `ChangeLog.kt` and `ChangeLogTest.kt` in `core/domain` (list), failing tests first. Full `scripts/verify.sh` passed at 09b6da7b;
  self-review found no logic bug, its nits are applied. No PR opened.

## Next (in order)
1. Orchestrator decides the size: about 620 counted lines (split above 500; CI guard fails above 600). Proposed split:
   PR 1 = logged-change types and `LogViewer` (H10 ranges, H19 names) with their example tests; PR 2 = `ChangeLog.page`
   (H20) with the property and boundary tests, from `main` after PR 1, as a row of its own.
2. Delete this file, set the finishing row `status = "done"`, open the draft PR.

## Decisions made
- A "page" of the log adds 20 lines to what was shown; a read limit of 5 a log can end it short (implementer, from H20).

## Open findings
- none

## Commands to resume
```
git fetch origin m3/log-merge-domain-24-2 && git checkout m3/log-merge-domain-24-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `mutation` takes about 30 minutes locally.
- `:app:kspDebugKotlin` "Number of loaded files in snapshots differs": delete `app/build/kspCaches`.

## Waiting on the owner
- none
