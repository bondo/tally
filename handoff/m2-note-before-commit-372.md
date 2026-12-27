# Handoff: M2-372 (branch m2/note-before-commit-372)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-372 (owner decision 8122053388 on #1704): before each change of an item the app looks at how much space is free on the
phone, and refuses the change, with the message that exists, when under 1 MiB is left (SYNC-01.2, SYNC-01.5).

## Done
- The trial, the change, its tests, the row (`done`) and the PR's text: all in PR #1764. No review round yet.
- A verifier's self-review found two majors, a minor and a nit; the first three are fixed, the nit is a known limit in the PR.
- CI's `selftests` was red: `scripts/test_google_services_release_gate.py` checks the exact call Hilt generates for the
  session, which now ends with the context. The expected call has that argument too; the check is as exact as before.

## Next (in order)
1. Take the first review round's findings, then delete this file again.

## Decisions made
- The check stays synchronous, on the tap's path, so taps keep their order by themselves.
- A refused change is a `Rejected` denial marked `noRoom`, not a new `DeniedWrite`: that names what the server refused, and
  tests check that each of its kinds can come up. Without the mark the app reads its minimum version again, which writes.
- Lists were split off for size as M2-372.2; the patch is in comment 8129316484 on #1764, from before `noRoom`.

## Open findings
- none (no review round)

## Commands to resume
```
git fetch origin m2/note-before-commit-372 && git checkout m2/note-before-commit-372
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- CI skips the `ui` job while the PR is a draft. To run the emulator tests without KVM: `ANDROID_I_WANT_MY_TCG=yes`,
  `-accel off`; the first start takes some 10 to 20 minutes. Turn off the Google apps and run
  `cmd package bg-dexopt-job --disable`. Shut it down with `adb shell reboot -p`, never by killing it.
- "Number of loaded files in snapshots differs" from KSP: delete the `kspCaches` folders under `build/`.
- Anything that changes what `SessionModule.firestoreSession` takes changes the call the release-gate test expects.

## Waiting on the owner
- none
