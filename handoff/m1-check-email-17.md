# Handoff: M1-17 part 2 (branch m1/check-email-17)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-17 check your email (screen 27, docs/milestones/M1.md M1-16 / M1-17 and R3-01 note). #498 was 841 counted lines, so it is split (ORCHESTRATION 7.1): part 1 on #498, part 2 from main after part 1 is squash-merged.

## Done
- Part 1 (#498): VerifyEmailViewModel, VerifyEmailActions, CreateAccountUiState.checkedEmail, SignInFlow `checkYourEmail` flag + `verifyEmail` slot (defaults keep old callers), their tests.
- Full version of both parts: commit d3d46c6 (ancestor of #498's branch history; a local branch m1/check-email-17-part2 may also exist).

## Next (in order)
1. New branch from main after part 1 merges. Restore from d3d46c6: `git checkout d3d46c6 -- <paths>` for VerifyEmailScreen.kt, VerifyEmailScreenTest.kt, CheckYourEmailColdStartTest.kt, MainActivity.kt, TallyApp.kt (verifyEmail slot), values/ and values-da/ strings.xml (verify_* strings, gate_verify_title removed), StartRoutingTest.kt (uses R.string.verify_title).
2. Set M1-17 status = "done" in docs/tasks.toml (not in part 1).
3. scripts/verify.sh, push, draft PR, WORKER-RESULT.

## Decisions made
- Check-your-email in the sign-in flow is only the in-memory flag from CreateAccountViewModel (R3-01); the gate path (new signed-in account) calls checkYourEmailShown() in a LaunchedEffect.
- Sign out from this screen discards unsent changes (an unverified account writes only its own record).
- Nothing under docs/product/ is touched (owner decision 7335894389).

## Open findings
- none

## Commands to resume
```
git fetch origin main && git checkout -b m1/check-email-17b origin/main
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Pre-commit hook builds the tree (about 6 min); a commit of tests only does not pass it.
- detekt MatchingDeclarationName: keep VerifyEmailActions in its own file.
- UiNoRawValuesTest forbids raw dp outside Theme.kt (use Sizes / EmptyStateBubble).
- A snackbar queues: dismiss currentSnackbarData before showing the next.

## Waiting on the owner
- none
