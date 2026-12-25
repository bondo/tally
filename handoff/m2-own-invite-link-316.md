# Handoff: M2-316, PR #1628 (branch m2/own-invite-link-316)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
H-03, H-05 and H-06 of #1207 comment 8075672231 (task M2-316 in `docs/tasks.toml`).

## Done
- All three fixes, test-first; the row is `done`. Full `scripts/verify.sh`: all ok but the 12 goldens not yet in the branch.

## Next (in order)
1. Goldens: one last commit of only the golden files. The pre-push guard refuses it until the `golden-update` label is on the PR (orchestrator's step).
2. Delete this file.

## Decisions made
- Left out, listed in the PR body: no line for the automatic finish of a deletion at app start; the Join button's "leave it first" after a lost answer (H-01's task).

## Commands to resume
```
git fetch origin m2/own-invite-link-316 && git checkout m2/own-invite-link-316
scripts/install-hooks.sh
scripts/screenshots.sh record
git status --short app/src/test/screenshots
```
Expected new files only, no changed ones: `DeleteAccountRunning_{en,da}_{light,dark}.png`, `DeleteAccountRunning_da_light_font200.png`,
`DeleteAccountRunning_en_dark_font200.png`, and the same six of `JoinScreenMember`.

## Facts that save time
- `:app:kspDebugAndroidTestKotlin` "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches`, then again.

## Waiting on the owner
- nothing
