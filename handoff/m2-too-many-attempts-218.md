# Handoff: M2-218, PR #1397 (branch m2/too-many-attempts-218)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-218 (first half of #786): Change password shows sign-in's too-many-attempts card, button disabled.

## Done
- Tests, code, task rows, self-review fixes (1375085c, dc81b047, 8f133485). Draft PR #1397.

## Next (in order)
1. Goldens: `scripts/screenshots.sh record`; expect only `app/src/test/screenshots/ChangePasswordTooManyAttempts_*.png`
   (6 files; test `ChangePasswordScreenScreenshotTest`). Look at them, commit last.
2. The push is refused until the orchestrator adds the golden-update label (after a review round). Report blocked.

## Decisions made
- Button comes back by editing a field, as on sign-in (task text).

## Open findings
- none

## Commands to resume
```
git fetch origin m2/too-many-attempts-218 && git checkout m2/too-many-attempts-218
scripts/install-hooks.sh
scripts/screenshots.sh record
```

## Facts that save time
- `kspDebugUnitTestKotlin` "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches app/build/generated/ksp`.
- `verify.sh --fast` took 1676 s here; the pre-push hook takes about 15 min or more.

## Waiting on the owner
- nothing
