# Handoff: M1-22.2, PR #608 (branch m1/change-password-22-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-22.2 (AUTH-11, docs/milestones/M1.md "M1-22 / M1-32 Account"): ChangePasswordViewModel over PasswordAccount.changePassword.

## Done
- d127bdf failing tests on a stand-in; 6e7727c view model + screen (screen parked for M1-22.4); ed12d50/da9e0f4 the
  self-review fix (an edit while busy drops only that field's error); d5b4ce3 split by size (screen, strings, screen
  test removed; M1-22.4 added; M1-22.2 done); 8145d9c pr = 608. Full verify.sh green before the first push.

## Next (in order)
1. Review rounds: fix findings above nit, then refresh the PR body's review table.
2. Final commit: delete this file.

## Decisions made
- Split by size before round 1 (about 800 counted lines with the screen), as PR #595 did; M1-22.4 restores 6e7727c.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m1/change-password-22-2 && git checkout m1/change-password-22-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-commit hook runs spotless/detekt on the working tree, not the index: keep unstaged work out of it.
- `verify.sh --fast` takes about 25 minutes here; run it in the background.
- Targeted: `./gradlew -q :app:testDebugUnitTest --tests '*ChangePassword*'`.

## Waiting on the owner
- none
