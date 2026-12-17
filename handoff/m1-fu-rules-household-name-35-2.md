# Handoff: M1-35.2, PR #1035 (branch m1/fu-rules-household-name-35-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-FU batch (docs/tasks.toml M1-35.2): #281 rules half (a creator lists and deletes their own invites under a tombstone),
#200, #242 and #250 checked against main (already fixed; #250's R7-01/R7-02 wording here).

## Done
- 36b77e6 failing tests; 7d3c4aa spike (a) case; e49f009 rules `leftover()` + PLAN/M1.md/ADR + new task; 8f4a9a2 self-review fixes, status done.
- Round 1 (reviewer session_013srDQfiHGASk8Nhw4KAdTE, comment 7815350712): changes_requested, R1-01..R1-03 minor, R1-04, R1-05 nit.
  Fix commit after 8f4a9a2: R1-01 (task renamed M1-35.2.1), R1-03 (fuzz "invite: delete" slots 5 and 7), R1-04 (comments,
  PLAN "The other writes"), R1-05 (M1-35.2.1 notes). R1-02: PR body says #250 stays open for the flow.md half and #281 until M1-35.2.1.

## Next (in order)
1. Wait for round 2 (a fresh reviewer starts on push); fix its findings.

## Decisions made
- R1-02: no `docs/product/flow.md` edit in this PR (agents/prompts/implementer.md: keep docs/product/ out of feature PRs); the
  reviewer's own alternative taken: the PR body keeps #250 open for that half, the pointer stays for the owner.

## Open findings
- none after the round-1 fix commit (R1-02 handled as above)

## Commands to resume
```
git fetch origin m1/fu-rules-household-name-35-2 && git checkout m1/fu-rules-household-name-35-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- In this sandbox every Gradle step of verify.sh fails ("kotlin-dsl ... not found", plugin portal not reachable); the PR touches no Kotlin/Gradle, CI is their gate.
- Firebase only: `cd firebase && npx firebase emulators:exec --only firestore --project demo-tally "npx jest test/<file>"`; the full rules run takes about 15 minutes.

## Waiting on the owner
- none
