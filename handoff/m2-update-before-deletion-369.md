# Handoff: M2-369 (branch m2/update-before-deletion-369)

Delete this file in the PR's final commit.

## Goal
M2-369: "Update the app" comes before an unfinished account deletion (draft PR #1678).

## Done
- Tests first (da90774), fix and self-review findings (ccb926d), pushed.

## Next (in order)
1. When #1664 is merged: merge `origin/main` (merge commit).
2. Make the second trace line of `StartResumeRoutingTest.kt` the class line for this task: add `// trace: M2-369 START-01.1 START-01.6 AUTH-04.4` in place of `// trace: M1-32.8 START-01.1 AUTH-04.4`.
3. Set M2-369 `status = "done"` in `docs/tasks.toml`, delete this file, refresh the PR body.

## Decisions made
- The resume starts at the update gate's first answer that needs no update, once per view model (the row).

## Open findings
- none

## Commands to resume
```
git fetch origin m2/update-before-deletion-369 && git checkout m2/update-before-deletion-369
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- "Number of loaded files in snapshots differs" from KSP: delete `app/build/kspCaches/debugAndroidTest`.
- Local `:core:domain:pitest` hit many minion time-outs; this PR changes no `core/domain` file, CI is the gate.

## Waiting on the owner
- none
