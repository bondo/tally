# Handoff: M2-372 (branch m2/note-before-commit-372)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-372, as planned anew (owner decision 8122053388 on #1704): before each change the app looks at how much space is free
on the phone, and refuses the change, with the message that exists, when too little is left (SYNC-01.2, SYNC-01.5).

## Done
- The first plan (note first, then commit) does not work: comment 8121346910 on #1764.
- The trial of the free-space check on an emulated phone, before any app code: a limit holds, 1 MiB. Figures below.
- Tests first (af11259), then the change (3894194): `FreeSpace` (domain) and `hasRoom`, asked in
  `FirestoreItemSteps.commit` (every item change), `ItemCommits.resend` and `giveBack`.
- Lists split off for size as M2-372.2; the patch is in comment 8129316484 on #1764.
- On the emulated phone: the item and list tests (6), all of `LostAfterRestartEmulatorTest` but the newest one,
  `ListCommitsEmulatorTest` and 4 of `QueuedWritesRulesEmulatorTest` passed.
- The read's cost: 150 to 650 reads fit in the time of one change on that phone.

## The trial
Emulated Android 14 phone, ext4, Firestore 27.3.0, offline. Lists of 10 and 2000 items, item names of 13 characters and of
200 emoji, 0 and 300 changes unsent; tick, add, edit, delete, rename, new list, one at a time and ten at once.
- The figure is true near zero: with 0, 4, 8 and 16 to 4096 KB left by filling the storage, `StatFs.availableBytes` said
  the same (once 0 for 8), and from 16 KB up at least that much could be written; below that nothing. `freeBytes` said
  142 MB at zero: it counts what is kept for the system, so it is of no use here.
- What a change takes while it is written: at most 104 KB, and 116 KB for ten at once.
- Firestore ended the app with 96 KB or less left, never above.
- So 1 MiB is some 9 times the most that was needed and 10 times the level at which the app ended.

## Next (in order)
1. Full `scripts/verify.sh`, the verifier's review, the PR's text, then the row to `done` and this file away.

## Decisions made
- The check stays synchronous, on the tap's path, so taps keep their order by themselves.
- Not in this PR: lists (M2-372.2), and pin, archive, the name and sharing (M2-372.1).

## Open findings
- none (no review round)

## Commands to resume
```
git fetch origin m2/note-before-commit-372 && git checkout m2/note-before-commit-372
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Emulator without KVM: `ANDROID_I_WANT_MY_TCG=yes`, `-accel off`; the first start takes some 20 minutes. Turn off the Google
  apps and `cmd package bg-dexopt-job --disable`: its compiling takes 200 KB of storage a second and spoils the figures.
  Shut it down with `adb shell reboot -p`, never by killing it.
- "Number of loaded files in snapshots differs" from KSP: delete the `kspCaches` folders under `build/`.

## Waiting on the owner
- none
