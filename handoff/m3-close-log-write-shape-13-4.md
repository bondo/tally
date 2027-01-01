# Handoff: M3-13.4, PR #1978 (branch m3/close-log-write-shape-13-4)

Delete this file in the PR's final commit.

## Goal
The write shape that closes another person's log, with `compat-11` (M3.md H9 and H13; TESTING.md section 10).

## Done
- `83ffb747` the failing tests; `f8ce6b1d` the shape, the forms, the fixture, M3.md H13 and the row (done); `838ec67c` a comment.
- Full `scripts/verify.sh` on `f8ce6b1d`: all green but `mutation` (out of memory, see below). Self-review: nothing above nit.

## Next (in order)
1. The `mutation` step alone, `./gradlew -q :core:domain:pitest`, and its result in the PR body.
2. Round 1 (R1 and S1) and its fixes.
3. Delete this file.

## Decisions made
- No form of `history.close.former` on a list that is being deleted or whose household is deleted: the app does not send it there
  (`FirestoreFormerMembers` ends). If M3-13.1 closes logs without reading the members, it adds the form.

## Open findings
- None.

## Facts that save time
- The `guards` check fails on size till the orchestrator adds `big-pr`: 1,101 of the lines are the fixture.
- CI skips `firebase` on a draft. Run the compat tests with `cd firebase && npx firebase emulators:exec --only firestore --project demo-tally "jest compat -t 'close of'"`; all of `compat` takes over 10 minutes.
- `mutation` beside `firebase-rules` ran out of memory in a 15 GB container.

## Waiting on the owner
- None.
