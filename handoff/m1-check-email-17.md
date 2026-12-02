# Handoff: M1-17 part 2 (branch m1/check-email-17)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-17 check your email (screen 27, docs/milestones/M1.md M1-16 / M1-17 and R3-01 note). #498 was 841 counted lines, so it is split (ORCHESTRATION 7.1): part 1 on #498, part 2 from main after part 1 is squash-merged.

## Done
- Part 1 (#498): VerifyEmailViewModel, VerifyEmailActions, CreateAccountUiState.checkedEmail, SignInFlow `checkYourEmail` flag + `verifyEmail` slot (defaults keep old callers), their tests.
- Full version of both parts: commit d3d46c6 (reachable through refs/pull/498/head, also after the branch is deleted).

## Next (in order)
1. After part 1 is squash-merged: `git fetch origin main refs/pull/498/head` (d3d46c6 is reachable only through that ref once the branch is deleted), then `git checkout -b m1/check-email-17-part2 origin/main` (the branch name matches the handoff only if you rename this file to handoff/m1-check-email-17-part2.md).
2. New files wholesale: `git checkout d3d46c6 -- app/src/main/kotlin/dk/bjarkebjarke/tally/signin/VerifyEmailScreen.kt app/src/test/kotlin/dk/bjarkebjarke/tally/signin/VerifyEmailScreenTest.kt app/src/test/kotlin/dk/bjarkebjarke/tally/signin/CheckYourEmailColdStartTest.kt`.
3. Changed files as a diff, so later changes on main stay (for example the signin_email_has_password string of #495): `git diff dc95d6f d3d46c6 -- app/src/main/kotlin/dk/bjarkebjarke/tally/MainActivity.kt app/src/main/kotlin/dk/bjarkebjarke/tally/TallyApp.kt app/src/main/res/values/strings.xml app/src/main/res/values-da/strings.xml app/src/test/kotlin/dk/bjarkebjarke/tally/start/StartRoutingTest.kt | git apply -3`. Resolve conflicts by hand; never restore a whole changed file.
4. Re-check CheckYourEmailColdStartTest against the part 1 fixes (the flow goes back to sign-in after the flag; checkedEmail is lower case).
5. Set M1-17 status = "done" in docs/tasks.toml (not in part 1); scripts/verify.sh; push; draft PR; WORKER-RESULT.

## Decisions made
- Check-your-email in the sign-in flow is only the in-memory flag from CreateAccountViewModel (R3-01); the gate path (new signed-in account) calls checkYourEmailShown() in a LaunchedEffect.
- Sign out from this screen discards unsent changes (an unverified account writes only its own record).
- Nothing under docs/product/ is touched (owner decision 7335894389).

## Open findings
- none

## Commands to resume
```
git fetch origin main refs/pull/498/head && git checkout -b m1/check-email-17-part2 origin/main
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
