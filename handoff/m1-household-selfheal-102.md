# Handoff: M1-102 (branch m1/household-selfheal-102)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-102 (docs/tasks.toml, docs/milestones/M1.md section 5 "M1-18 / M1-31 Household data"): the start-up self-heal in
core/domain, the notices with the household name (PLAN 3.1 HH-06 household name, P8), the store's delete. Split for size:
FirestoreHouseholdStart and the emulator tests are M1-187, the sign-out deletion and the app wiring M1-186.

## Done
- Tests first (7106ff4), first implementation (2110bb7, held the Firestore draft, removed again in the next commit).
- Self-review (verifier) fixes: the writes (clear, copy delete) moved to acknowledge, forget() for the sign-out, a
  concurrency test, independent property tests.

## Next (in order)
1. Review rounds: fix findings above nit, minors of about 30 lines or fewer.
2. Final commit: delete this file (status done is already set).

## Decisions made
- Notice first, writes at acknowledge (self-review major: a process death between a start-up clear and the
  acknowledgement lost the notice for good). Recorded in the M1-102 notes.
- New tasks M1-186 and M1-187 (split, size: about 640 counted lines in full).

## Open findings
- R1-02 minor, fixed: the concurrency test gates the fake's read; it fails without the lock in pending() (two reads) and
  without the lock in acknowledge() (the notice comes back), checked by removing each lock locally.
- R1-01 nit, R1-03 nit: accepted by the orchestrator, no change.

## Commands to resume
```
git fetch origin m1/household-selfheal-102 && git checkout m1/household-selfheal-102
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- verify.sh takes more than 10 minutes here: run it in the background with a long timeout.
- Counted lines: `git diff --numstat origin/main... -- . ':!docs' ':!handoff' ':!*.md'` (499 after round 1; keep it at 500 or below).

## Waiting on the owner
- none
