# Handoff: M2-20.4 (branch m2/denied-replay-20-4, PR #926)

## Done
- Domain half of M2-20.4 (DeniedCreates, CountedWrites.replay, Edit.fields), test first; the wiring is M2-20.4.1.
- Self-review, round 1 (R1-01, R1-02, S1-01, S1-02) and round 2 (S2-01 = R2-03, S2-02 = R2-01, R2-02) fixed, tests first.

## Commands to resume
```
git fetch origin m2/denied-replay-20-4 && git checkout m2/denied-replay-20-4
scripts/install-hooks.sh
scripts/verify.sh
```
