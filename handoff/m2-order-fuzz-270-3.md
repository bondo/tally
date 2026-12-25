# Handoff: M2-270.3 (branch m2/order-fuzz-270-3)

## Goal
The rules fuzz knows a list's order and `sort`; older write shapes pass on a list in My order (M2.md section 9, K14, K15).

## Done
- Failing tests first, then the generator (`ORDERS`, `besides` in `firebase/test/fuzz.ts`), a mutant per condition, the compat form.
- First full run: every mutant found, the model and the rules agree on 9,000 cases (no gap in the rules of #1603). Self-review
  by a verifier: 2 minors, 4 nits, all fixed.

## Next (in order)
1. Case numbers renewed after the review fixes (done); 20,000 cases on a new seed agree too.
2. The full `scripts/verify.sh` passed on 40548b2 (firebase-rules 343 s, the whole run about 50 minutes); the orchestrator is told (done).
3. Open NO PR until #1603 is in main and the orchestrator says so: then merge main (a merge commit), delete this file, open the draft PR.

## Decisions made
- Branched from #1603 at ca549377 (orchestrator).

## Open findings
- none

## Facts that save time
- fuzz-mutants, fuzz and compat-run together take about 7 minutes with 4 workers on one emulator.
