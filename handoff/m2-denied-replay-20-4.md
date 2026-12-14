# Handoff: M2-20.4 (branch m2/denied-replay-20-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-20.4 (docs/tasks.toml): the domain half of replaying a denied create's later ticks and edits once its item exists.

## Done
- `DeniedCreates`, `CountedWrites.replay`, `ItemChange.Edit.fields`, with table and property tests; split before review:
  the data wiring and emulator tests are M2-20.4.1 (written at d50392a, 97344f8, reverted in 51fbc86).
- Self-review (verifier): major and minors 2, 3 fixed (286be70 tests first, ac89f06); nits fixed.

## Commands to resume
```
git fetch origin m2/denied-replay-20-4 && git checkout m2/denied-replay-20-4
scripts/install-hooks.sh
scripts/verify.sh
```
