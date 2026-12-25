# Handoff: M2-270.2.1, moves in a list's order document (branch m2/order-moves-rules-270-2-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The rules allow a move in `lists/{lid}/order/hand` (`docs/milestones/M2.md` section 9: K1, K7, K10, K12, K14).

## Done
- Rules, model, fuzz template, tests: d037040 (red), 5dfc98b, 75f48bc (red), 80566da. PLAN 3.1 and 3.3, ADR 0002 (e), M2.md K14.
- The task is `done` in `docs/tasks.toml` (65a7efd).
- Full `scripts/verify.sh` at 80566da: all steps passed (1118 s); `firebase-rules` 2277 tests passed.
- 21 hand-made mutants of `movesItems`, `validPlaces` and `allow update`: `order.test.ts` catches each.
- Self-review by a verifier: 2 minors, both fixed in 80566da and 75f48bc.

## Next (in order)
1. Wait until #1575 is squash-merged. Then merge `origin/main` (a merge commit) and check that `git diff origin/main` holds only this task (about 150 lines).
2. Run `scripts/verify.sh`, delete this file, push, and open the draft PR with the template filled in.
3. Post the WORKER-RESULT on the PR.

## Decisions made
- `validPlaces` also splits the joined places and compares the count, so one entry cannot hold several places. The plan (K14) accepted
  two in one entry, but the rule then took any number: 300,000 in one entry (about 900 KB) passed on the emulator. K14 and PLAN say so now. Implementer, after the self-review.
- The anchors of two pins mutants in `fuzz-mutants.ts` got `ids.join(',').matches(` in front, as the ids' pattern now occurs twice in the rules. The mutants are the same.
- No new fuzz mutants here: M2-270.3 adds them.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/order-moves-rules-270-2-1 && git checkout m2/order-moves-rules-270-2-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Until #1575 is in `main`, the pre-push hook counts its 472 lines too (619 in all).
- One suite: `cd firebase && npx firebase emulators:exec --only firestore --project demo-tally "jest order.test"`.

## Waiting on the owner
- none
