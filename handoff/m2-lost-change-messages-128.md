# Handoff: M2-128.1 / PR #1256, fix round 2 (branch m2/lost-change-messages-128)

Delete this file in the PR's final commit.

## Goal
Fix the round 2 findings of PR #1256 (comments 7960157578 and 7960270272), then push once for round 3. The reviewed code is 1335141; after it only this file was added.

## Done
- All round 1 findings except R1-07 (nit), commits 847e0ea..2a984bb. `main` with #1278 (U-03) merged in 1335141.
- `scripts/verify.sh` passed in full on 1335141. Nothing of round 2 is started.

## Next (in order)
1. Get the orchestrator's answer on where R1-07 goes (see Open findings, R2-02).
2. R2-03: change the two tests (6 lines net, the exact changes are in the finding). They pass on the present code, so show that they catch the three wrong changes named there: make each one, see the test fail, restore. Say so in the commit message.
3. R2-01, R2-02 and S2-01, R2-04: see below.
4. Delete this file, check the size, run `scripts/verify.sh`, push, refresh the PR body (round 2 row, test evidence, known limits), post the WORKER-RESULT.

## Decisions made
- List ids in `LostElsewhere.known` are forgotten when a list is opened, not at sign-out: a change can only be lost on a list that was opened. Both reviewers accept it.
- `OpenListViewModel.elsewhere` is internal: a 12th function on the view model breaks detekt's limit of 11.

## Open findings
- R2-01 (major): add `// trace: M2-128.1` above `ofTwoPhonesAddingThe2001stItemOfflineOneIsDeniedAndTheNextAddAnswersListFull` in `CountedRacesEmulatorTest.kt`. I read the test: it asserts a denial told on `Items.denials` while the list is not open. Then check `python3 -I scripts/coverage_model.py --json`.
- R2-02 and S2-01 (minor): R1-07 must leave the notes of M2-128.2. The size decides how:
  - 493 counted lines now, plus 1 (R2-01) and 6 (R2-03), is 500. The orchestrator's rule is to stop above 500.
  - A new row (M2-128.4) adds about 12, so about 512: over.
  - A follow-up issue adds none. Both reviewers recommend it, and so do I. Filing it is the orchestrator's decision (docs/FOLLOW-UPS.md).
  - Either way, correct the size in the row in place: D-04 is 506 to 508 lines at 9ee6932, not about 490.
- R2-03 (minor): Next, step 2.
- R2-04 (nit): the KDoc of `LostElsewhere.deletedHere` must say that only the loss is not told of. Keep the line count.

## Commands to resume
```
git fetch origin m2/lost-change-messages-128 && git checkout m2/lost-change-messages-128
scripts/install-hooks.sh
./gradlew -q --console=plain :app:testDebugUnitTest --tests '*.HomeNoticeTest' --tests '*.OpenListOfflineBannerWiringTest'
python3 -I scripts/pr_size.py
scripts/verify.sh
```

## Facts that save time
- This file counts in the PR size until it is deleted.
- `verify.sh` takes 40 to 50 minutes, the pre-push hook about 10 more. Start verify in the background, not under nohup, and wait for it in the foreground.
- In a fresh container the first Gradle run can fail with "kotlin-dsl plugin not found". The plugin portal was only slow: run `./gradlew help` again until it passes.
- `main` was 3 commits ahead and merged without a conflict when this was written.
- Seen by the round 2 reviewer, not from this PR: another list opened within 0.75 s of leaving the first opens blank. Worth a follow-up issue; the orchestrator decides.

## Waiting on the owner
- nothing
