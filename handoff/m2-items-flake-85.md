# Handoff: M2-85 (branch m2/items-flake-85, PR #833)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Find and fix why `ItemsEmulatorTest.anOfflineEditAndTickOfAnItemAnotherPhoneDeletedDoNotBringItBack` times out at 10000 ms (`WAIT_MS` of `until`) in the `ui` job, about 1 in 125. No retry, no longer timeout.

## Done
- 7bbc6aa: `until` names the wait and reports each state the list showed (with ms) when it times out.
- 6ad1aea: diagnosis only, TO REVERT: six `stressN` tests of 20 runs of the scenario (`offlineEditOfADeletedItem`, `stress()`), 121 runs per `ui` run.
- Draft PR #833 opened.

## Next (in order)
1. Read the failing state from the `ui` job on #833 (failing_tests.py output: "Timed out after 10000 ms waiting for ...; the list showed [...]"). If green, rerun until it fails (about 60 % per run).
2. Write the test that fails for that cause, then fix (test or `FirestoreItems.open`), revert 6ad1aea's stress tests (keep the extraction only if the fix needs it).
3. Set M2-85 in docs/tasks.toml (the row does not exist on main yet: add it, status done, milestone M2, depends_on []); record the local verify run times in the PR body; delete this file.

## Decisions made
- No emulator here (no /dev/kvm): causes below are unconfirmed hypotheses.

## Hypotheses (unconfirmed)
- The wait is `shown.item()` after the add, or the final `until items empty` after reconnect.
- At reconnect `synced()` returns on the write rejections, then `restoreProjectRules()` runs while the watch listens may still be (re)establishing: a listen error with `local` set and `sent()` false ends the flow in `AccessLost` for good (FirestoreItems.open retryWhen/transformWhile).
- `Loading` when the items snapshot is empty and from cache while the list copy still has `itemCount > 0`.

## Commands to resume
```
git fetch origin m2/items-flake-85 && git checkout m2/items-flake-85
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `scripts/verify.sh --fast` takes about 15 min here; spotless and detekt also run in the pre-commit hook (max line length 120).
- The `ui` emulator tests run only in CI.
