# Handoff: M2-77.2 compat parser, world and scenarios (branch m2/compat-parser-world-77-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-77.2 (docs/tasks.toml, docs/TESTING.md section 10): the write parser, the seeded world and a scenario for every
write-shape fixture write, offline. The runner is M2-77.3.

## Done
- 8f3b4b6 failing tests (parser negatives naming the write, uncovered, sentWrites with a hand-made two-alternative set).
- 1cbdec5 the code in firebase/test/compat.ts, taken from m2/compat-runner-77.2 (24b7370) on top of main's M2-77 code.
- docs/tasks.toml: M2-77.2 done; M2-77.3's notes name UIDS (left out here: only the runner reads it once the parser
  restricts actors).

## Next (in order)
1. Review round 2; fix findings in compat.ts / compat.test.ts.

## Decisions made
- UIDS moved to M2-77.3 (unused here; eslint no-unused-vars). uncovered checks the group only: the parser already
  refuses an actor outside ACTORS.
- Self-review verifier: fixed the trace tag (one task id per `trace:` line) and pinned each scenario's key
  (`groups` exported for its test).
- Parser errors name the file and the write (`compat-1.json: list.rename: unknown method put`).

## Open findings
- Round 1 (PR #1185): R1-04 major, R1-01 minor, R1-02 nit, R1-03 nit: all fixed (tests checked against each
  reviewer mutant; R1-03 by Object.hasOwn). Second reviewer: no findings.

## Commands to resume
```
git fetch origin m2/compat-parser-world-77-2 && git checkout m2/compat-parser-world-77-2
scripts/install-hooks.sh
cd firebase && npm ci --ignore-scripts && npx jest test/compat.test.ts   # offline, under a second
scripts/verify.sh
```

## Facts that save time
- The clone's local `main` and `origin/main` can be stale: `git fetch origin main` before diffing or sizing.
- compat.test.ts needs no emulator; the full verify.sh takes about 40 minutes (firebase-rules is the long step).

## Waiting on the owner
- none
