# Handoff: M2-19, PR #781 (branch m2/items-data-19)
Delete this file in the PR's final commit. Goal: docs/tasks.toml M2-19 (split: the Save is M2-19.1).
## Done
- Round 1 fix round: tests 9228331, then fixes for R1-01, R1-03, R1-07 and rows R1-04, R1-05, R1-09, KDoc R1-08.
## Next
1. Wait for round 2; the ItemsEmulatorTest's first CI run (`ui` job) is the real check of R1-01 and R1-07.
## Open findings
- R1-06 minor: proposed deferral (unshare/removal while open); R1-02's ListFull and deleting tests came after code (history).
## Facts that save time
- Counted lines are close to the guard's 600 (no big-pr label): keep fixes small.
