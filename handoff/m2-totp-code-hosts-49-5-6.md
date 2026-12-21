# Handoff: M2-49.5.6 (branch m2/totp-code-hosts-49-5-6)

Delete this file in the PR's final commit.

## Goal
Host the code screen (`SecondFactorRoute`, merged in #1163) in change password, Delete account and the start's finish of a deletion (docs/tasks.toml M2-49.5.6). Set the row to done in the finishing PR.

## Done
- SecondFactorHost (slot-based, no ViewModel forwarding), wired in change password, Delete account (AccountScreens, with TwoStepModels) and the start's finish (TallyApp FinishDeletion + MainActivity); tests: SecondFactorHostTest, AccountSecondFactorHostsTest, 4 new StartResumeRoutingTest cases (green locally); SecondFactorScreenScreenshotTest written; tasks.toml set to done.

## Next (in order)
1. Push everything (done before goldens), then `scripts/screenshots.sh record`, commit the goldens LAST and push; if the guard refuses (golden-update label), post WORKER-RESULT blocked naming the goldens and stop.
2. Delete this file in the final commit; PR body with verify --fast times; WORKER-RESULT on the PR.

## Facts that save time
- Container had Maven Central 429 for Gradle: the pre-commit hook (spotless/detekt) could not run, so nothing Kotlin was committed.
- Commands: `git fetch origin m2/totp-code-hosts-49-5-6 && git checkout ...; scripts/install-hooks.sh; scripts/verify.sh --fast`.

## Waiting on the owner
- none
