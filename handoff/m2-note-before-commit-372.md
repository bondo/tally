# Handoff: M2-372 (branch m2/note-before-commit-372)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-372: a change that cannot be noted on a full phone is not handed to Firestore, so Tally stays open (SYNC-01.2,
SYNC-01.5). The row says: first show that the note fails when Firestore would; if it does not, stop and report.

## Done
- The fault was tried on an emulated phone. **The note does not fail when Firestore would, so the work stopped there.**
  No product code and no test was written.

## What was measured
Emulated Android 14 phone (API 34 `google_apis` x86_64, `/data` on ext4), Firestore 27.3.0, offline, a list of 100 items.
A debug test process of the app filled its storage till a write of 4 KB failed, gave some KB back, then ticked: the note
with the app's own `DataStoreQueuedChangeStore`, then a counted batch as a tick sends it. It called both directly, not
through `ItemCommits`. The source of the test is in a comment on the PR.

| Free when it began | The note | Firestore's write after it |
|---|---|---|
| 0 KB | not written (1 run) | not made; without a note before it, it ended the app (1 run) |
| 4 KB | written | ended the app at tick 1 (1 run) |
| 8 KB | written | ended the app at tick 1 (2 runs) |
| 16 KB | written | ended the app at tick 1 (1 run) |
| 32 KB | written | ended the app at tick 1 (2 runs; also 1 run without a note) |
| 48 KB | written | 5 ticks were stored, the 6th ended the app (1 run) |
| 64 KB | not tried together | without a note: 40 ticks stored, no crash (1 run) |

- So in 7 of 7 runs with 4 to 48 KB free the note was written and the app still ended ("Internal error in Cloud Firestore").
- Why: the note is a file of some 150 bytes, one block of 4 KB. Firestore's SQLite keeps a rollback journal, so one tick
  writes several pages of 4 KB.
- The note alone, with 0 KB free: it failed at once in 3 of 4 tries; in the other, 7 were written first. Other apps
  free and take space all the time.
- Left out: a first run in which the list was still being stored when the storage was filled.

## A way that worked in the trial
Before the note, write 256 KB to a file, sync it and delete it; when that fails, neither note nor commit. In one run over
ten amounts (0, 8, 32, 64, 128, 200, 240, 260, 280 and 320 KB free) it refused at 240 KB and below, 26 ticks went through
above that, and Firestore never ended the app.
- 256 KB is a guess, not derived. A bigger list, a long name or many unsent changes were not tried.
- It is not a guarantee: another app can take the space between the trial write and the commit, and Firestore also writes
  what others changed (the row accepts that one).
- It costs 256 KB of writing for each change.

## Not known
- What the wait adds to a tick. This phone ran without hardware acceleration, so its times say nothing. Measure on CI's
  emulator (it has KVM) or a real phone.
- A phone with f2fs, as many real ones have; only ext4 was tried.

## Next (in order)
1. The orchestrator or planner decides: the trial write above, another way, or drop the row. M2-372.1 and M2-375 depend on it.
2. Then test-first, as the row says. See the facts below.

## Decisions made
- Stopped before any code: the row and the task message both say so.

## Open findings
- none (no review round)

## Commands to resume
```
git fetch origin m2/note-before-commit-372 && git checkout m2/note-before-commit-372
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Emulator without KVM: `ANDROID_I_WANT_MY_TCG=yes`, `-accel off`; the first start takes some 15 minutes. Then turn off the
  Google apps, or a test process does not start within 3 minutes.
- DataStore is on the test classpath of `:app`, not of `:core:data`, whose dependency verification lacks its metadata.
- Read from the code, for whoever builds it: `FirestoreItems` plans a tick on the phone's copy, so while a note is being
  written the copy does not have that tick yet, and a second tap on the item would plan on the old have. The whole call
  (read, plan, note, commit) has to keep the order of the taps, not only the commit. `FirestoreItemSteps.commit` asks the
  copy right after the commit to settle the history, and expects to be on the main thread; that has to come after too.

## Waiting on the owner
- none
