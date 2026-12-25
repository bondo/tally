# Handoff: M3-24.4 (branch m3/change-log-port-24-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The port of the log of changes, its fake and contract tests, and `HouseholdMember.joinedAt` (docs/tasks.toml row M3-24.4,
docs/milestones/M3.md H19, H20, H22).

## Done
- All of the row, on top of 4f1e1d0b (#1594). `scripts/verify.sh` passed at 406c0594 (hook tests, rules and gate tests skipped by CI scope).
- Self-review by a verifier: its findings 2 to 9 and 11 are fixed, but for the `Run` branch below.
- Not run: the emulator tests (no emulator here), so CI is their first run.

## Next (in order)
1. The orchestrator decides the split: 814 counted lines against 4f1e1d0b, above the 500 of §7.1 and the CI guard's 600.
2. When told: merge `main` (merge commit, after #1594 is in), open the draft PR, set the row `done`, delete this file.

## Decisions made
- Proposed split (implementer): (a) `HouseholdMember.joinedAt` with its emulator tests, about 55 lines; (b) the port, the world,
  the expectations, the sharing contract and the fake online, about 490; (c) the page and offline contracts and the fake
  offline, unsent and failed reads, about 270.
- `lines` is a cold `Flow`, so the port needs no `close`.
- Long contract scenarios tick and untick by turns, so no lines fold into one (H21).

## Open findings
- Self-review 10, nit, open: a third copy of the Timestamp to Instant conversion (FirestoreHouseholdDetails.kt).

## Commands to resume
```
git fetch origin m3/change-log-port-24-4 && git checkout m3/change-log-port-24-4
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- M3-24.3.1 adds `LogRow.Run`: once it is in, `told()` in ChangeLogExpectations.kt needs a branch for it, or it does not compile.
- `:app:ksp*Kotlin` failing with "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches`.
- The full verify takes over 30 minutes (mutation alone 18): give a background run a longer timeout.

## Waiting on the owner
- Nothing.
