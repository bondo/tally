# Handoff: M2-181 / PR #1331 (branch m2/account-screen-wireframe-181)

## Goal
Account follows wireframe 18 (#785), without the Household row (split to M2-181.1, docs/tasks.toml).

## Done
- Tests 222c444, code 443a587, self-review fixes 6893da58. PR open as draft.
- Round 1 fix round: tests 9523be6, fix c5952d6 (R1-01, R1-02, owner decision 7972141982 items 3 and 4; item 2: wording kept).
  `verify.sh --fast` passes.

## Next
1. Goldens: `./gradlew :app:recordRoborazziDebug --tests 'dk.bjarkebjarke.tally.account.*ScreenshotTest'`. Expected changes: only the 12
   `app/src/test/screenshots/AccountScreen*.png` (tests in AccountScreenScreenshotTest). Commit them last and delete this file in that commit.
2. The push is refused until the orchestrator adds `golden-update`; never add it.

## Waiting on the owner
- Nothing blocks; whether Back from the household screen returns to Account belongs to M2-181.1.
