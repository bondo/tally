# Handoff: M2-25 lazy anonymise of former members, part 1 (branch m2/anonymise-25)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2.md L6 and Q1 A: a reader of an open list nulls item uids of people who are neither the list's creator nor a
current member. Split before review (section 7.1): this PR is the planner and the Firestore half; M2-25.1 wires it
into `FirestoreItems.open`.

## Done
- `FormerMembers` (core/domain/list) with property tests: 71436ad (failing), 1f7d70f.
- `FirestoreFormerMembers` (core/data/list) and `FormerMembersEmulatorTest` (ui job): f9c5b36 (failing, stub), 2e17b05.
- tasks.toml: M2-25 done with split notes, new row M2-25.1 (M2-37 and M2-39 depend on it).

## Next (in order)
1. Draft PR, CI, verifier subagent, review rounds; delete this file in the final commit.

## Decisions made
- Split: the open-list wiring moves to M2-25.1 (637 counted lines with it, over the CI guard's 600).
- A page that fails NOT_FOUND (an item deleted in between) is benign too, as PERMISSION_DENIED; three passes at most.
- The caller's own uid always counts as current; no member read when every uid is the creator's or the caller's.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/anonymise-25 && git checkout m2/anonymise-25
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The emulator tests run only in CI's `ui` job; locally compile them with `:core:data:compileDebugAndroidTestKotlin`.
- Maven Central can answer 429 on a cold Gradle start: retry after a pause.

## Waiting on the owner
- none
