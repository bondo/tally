# Handoff: M1-101 household reads (branch m1/household-reads-101)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-101 (docs/tasks.toml; PLAN 3.1 Reads, HH-02, HH-06 household name, Expired invites): the household screen's reads,
the household-name copy, revoke and the expired-invite cleanup, with emulator tests for two and three users.

## Done
- 33b0e97 tests first (red: HouseholdReadsTest 5/5, PreferencesHouseholdNameStoreTest 3/5 failed).
- 3b70c6a implementation: `HouseholdDetails` + `FirestoreHouseholdDetails`, `HouseholdNameStore`, createInvite saves the copy.
- Split commit: the SharedPreferences store moved to new task M1-132 (size; draft stays in 3b70c6a). M1-101 set done.

## Next (in order)
1. Draft PR open; review rounds per REVIEW.md. No rules change, so no security-rules area.

## Decisions made
- Reads in a separate interface/class: detekt TooManyFunctions (11) on FirestoreHouseholds; `started` and the
  collection constants are now internal top-level in FirestoreHouseholds.kt.
- A non-member's household read is `Gone` (refused), like a removed member's.

## Facts that save time
- Killing verify.sh during a gate self-test can poison the local build cache (a `probe` class in core/domain):
  `./gradlew --stop`, then `:core:domain:clean :core:domain:compileKotlin --no-build-cache`.
- M1-FU depends implicitly on every task since #424: keep its `depends_on` [].
