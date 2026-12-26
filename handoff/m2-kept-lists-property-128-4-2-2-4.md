# Handoff: M2-128.4.2.2.4 (branch m2/kept-lists-property-128-4-2-2-4)

Delete this file in the PR's final commit.

## Goal
A reliable property test of `KeptLists` on a simulated phone and server (the row in `docs/tasks.toml`).

## Done
- 8984883 failing example and the property (`KeptListsPropertyTest`, model `RefusedPhone`), 36a9fa3 the fix in `KeptLists.seen`, 010ce37 the rows (.4 done, a rule for .2), 48728fc the fixes of the self-review; after that only four blank lines went, for size.
- Full `scripts/verify.sh` on 48728fc: `verify: all steps passed (some skipped)`, 36 min (mutation 919 s, on a loaded container).

## Next (in order)
1. Wait for the orchestrator's message that #1590 is in main. Until then: no PR (orchestrator's note).
2. Merge `origin/main` with a merge commit, run the full `scripts/verify.sh`, delete this file, push, open the draft PR (labels are the orchestrator's).
3. Post the WORKER-RESULT on the PR.

## For the PR body
- 9.15 million runs of the model without a failure (7 min, at the first full version), 1.4 million more on the final one; the test of a361bcd failed in about 1 of 90,000.
- Faults put in, failures per 2,000 runs: the fix of `KeptLists` off 185; `>=` in `lost` 28; `settled` does not show the copy again 0.4; a removed item shown 1.5. Without .2's rule for an Undo 65 of 1.7 million runs fail.
- Not caught by it, only by the examples of `KeptListsTest`: `waiting` ignored, `refused` a no-op, an item found but not read since leaves. An item with an open change that leaves (S1-02 of #1590) failed 1 of 1.6 million.
- Mutation run: 119 of 127 mutants in `KeptLists.kt` killed; 2,351 in the module, 88%.
- Self-review by a verifier: 1 blocker (trace tag format), 1 minor (the fixed case was seldom reached), 2 KDoc nits; all fixed in 48728fc.
- Not tested: anything on an emulator; nothing calls `KeptLists` yet.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/kept-lists-property-128-4-2-2-4 && git checkout m2/kept-lists-property-128-4-2-2-4
scripts/install-hooks.sh
```

## Facts that save time
- Do not kill a running Gradle: it damages the KSP cache of `app/build` ("Number of loaded files in snapshots differs"); then delete `app/build`.
- Size: 498 counted lines against 562ffc8 without this file; against main it counts #1590 too until that is merged.

## Waiting on the owner
- none
