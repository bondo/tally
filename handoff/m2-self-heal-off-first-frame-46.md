# Handoff: M2-46 / PR #1323 (branch m2/self-heal-off-first-frame-46)

Delete this file in the PR's final commit.

## Goal
#713 fix 2b: the start does not wait for the self-heal's server reads. The brief is row M2-46 in `docs/tasks.toml`.

## Done
- `pending()` answers at once; `startCheck()` runs in the application scope, one at a time; a notice needs two reads; `forget()` cancels a check.
- Self-review done. main with #1289 and #1307 merged (0d730ab2). The PR body holds the scope, evidence and figures.

## Next (in order)
1. Round 1 of the review; fix its findings.
2. The offline figure below: find the cause, then fix it or put the trade-off to the owner. Nothing is changed for it yet.
3. Final commit: delete this file.

## Open findings
- **Offline Fully drawn got slower** (run 51179410627, set O): base median 518 ms, head 853 ms. 7 of 9 head runs are at 828 to 942 ms, two at 512 and 543; all base runs but one are at or below 531.
  - Likely cause, not verified: `MainActivity` collects the lists beside the gates. Base drew the home once, with its rows. Head draws the home still loading first, then again with the rows, and Fully drawn waits for the rows.
  - Check it with the M2-153 trace sections before changing anything.
- **P-RTT was dropped** because `delay_took_effect` (`scripts/startup_measure.py`) wants every APK to get slower by the delay. Head does not, which is what this change is for. It needs its own tooling task.

## Facts that save time
- In tests call `startCheck()` where the check must have run: `pending().first()` is now always the value before it, so `shouldBe null` on it proves nothing.
- `SelfHealNotices` is at detekt's limit of 11 functions; `heal()` is close to the complexity limit.
- The PR is at 504 counted lines without this file (CI fails above 600).
- CI's red `unit` on 0e571e94 was `ConfigurationChangeTest`, the Firestore flake of #1295, fixed on main by M2-167.
- `core/data` androidTests run only in the `ui` job. A full `scripts/verify.sh` takes about an hour here, the push hook 10 minutes.

## Commands to resume
```
git fetch origin m2/self-heal-off-first-frame-46 && git checkout m2/self-heal-off-first-frame-46
scripts/install-hooks.sh
scripts/verify.sh
```

## Waiting on the owner
- none
