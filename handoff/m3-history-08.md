# Handoff: M3-08 (branch m3/history-08)

Delete this file in the PR's final commit.

## Goal
M3-08: rules for the start of a list's history, its log documents and who finds them (docs/tasks.toml row, PLAN 3.1 History rows).

## Done
- Rules, `history-log.test.ts`, model, fuzz templates and mutants, PLAN data-model block. Branched from 19ad313e, the head of #1573.
- Self-review (verifier): 2 minors and 6 nits, all fixed. Scratch mutation pass on `history-log.test.ts`: 25 of 25 mutants of the new rules killed.

## Next (in order)
1. Wait until the orchestrator writes that #1573 is in main; no PR before that.
2. Merge main (merge commit). With #1575: keep both shapes in `updatesList` ((5) the order, (6) the history), both path blocks in PLAN 3, and
   in `fuzz.ts` all templates in `ITEMS`, with the offset of `ITEMS[item - N]` = 32 minus its length. Then `cd firebase && npm run renew-fuzz-cases`.
3. Set M3-08 to `done` in docs/tasks.toml, full `scripts/verify.sh`, delete this file, open the draft PR.

## Facts that save time
- Size: about 500 counted lines with the tasks row; anything more needs a cut elsewhere.
- Mutant texts must not start with `"!` (the guard reads it as a disabled test) and must stay once in the rules, also after #1575.
