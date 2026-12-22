# Handoff: M2-181 / PR #1331 (branch m2/account-screen-wireframe-181)

## Goal
Account follows wireframe 18 (#785), without the Household row (split to M2-181.1, docs/tasks.toml).

## Done
- Tests 222c444, code 443a587, split after it. Unit tests, spotlessCheck, detekt and `verify.sh --fast` pass.
- PR open as draft, body filled in.

## Next
1. Goldens: `./gradlew :app:recordRoborazziDebug --tests 'dk.bjarkebjarke.tally.account.*ScreenshotTest'`. Expected changes: only the 12
   `app/src/test/screenshots/AccountScreen*.png` (tests in AccountScreenScreenshotTest). Commit them last and delete this file in that commit.
2. The push is refused until the orchestrator adds `golden-update`; never add it.

## Waiting on the owner
- Nothing blocks; the questions are in the PR body.
