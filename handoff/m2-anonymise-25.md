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

## Next (in order)
1. Review rounds and CI (the ui job runs FormerMembersEmulatorTest); delete this file in the final commit.

## Decisions made
- The caller's own uid always counts as current; no member read when every uid is the creator's or the caller's.

## Open findings
- none yet

## Facts that save time
- The emulator tests run only in CI's `ui` job; locally compile them with `:core:data:compileDebugAndroidTestKotlin`.

## Waiting on the owner
- none
