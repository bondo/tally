# Handoff: M2-25 lazy anonymise of former members, part 1 (branch m2/anonymise-25)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2.md L6 and Q1 A: a reader of an open list nulls item uids of people who are neither the list's creator nor a
current member. Split before review (section 7.1): this PR is the planner and one pass over Firestore; M2-25.1 adds
the read again and retry and the open list's call (first versions in 2e17b05 and f604879).

## Done
- `FormerMembers` (core/domain/list), property tests: 71436ad (failing), 1f7d70f.
- `FirestoreFormerMembers` (core/data/list) and `FormerMembersEmulatorTest` (ui job): 9457e80 (tests), 8e67346.
- tasks.toml: M2-25 done with split notes, new row M2-25.1 (M2-37 and M2-39 depend on it).
- Draft PR #839; full verify green; verifier self-review minors fixed in dae79ad; WORKER-RESULT posted.

- Approved at 9484c61; merged origin/main (#840 M2-21, #847) in 7131d4a: one conflict, docs/tasks.toml M2 exit row
  depends_on, resolved as the union (main's M2-21.1, M2-21.2 plus this PR's M2-25.1); full verify green after it.

## Next (in order)
1. Delta review of the merge and a new approval, then CI (the ui job runs FormerMembersEmulatorTest); delete this file in the final commit.

## Decisions made
- The caller's own uid always counts as current; no member read when every uid is the creator's or the caller's.

## Open findings
- Round 1 (reviewer, second reviewer): R1-01 major, R1-02 major, R1-04 minor, R1-05 nit, S1-01 nit fixed in 1feef62;
  R1-03 minor fixed in 7a27205 (FormerMembers.needsMembers; the data layer's skipped query itself is not observable
  without a read counter: deferred to M2-25.1 by the orchestrator, named in its notes)
- Round 2: R2-01 minor (a member who is not the creator keeps their own uids with no members read) fixed by a test

## Facts that save time
- The emulator tests run only in CI's `ui` job; locally compile them with `:core:data:compileDebugAndroidTestKotlin`.

## Waiting on the owner
- none
