# Handoff: M2-260, the switch of the `ui` job (part 2)

Delete this file in the final commit of the part 1 PR; it stays readable in that PR's history.

## Goal
`ui` runs as three parallel parts behind a final `ui` job (owner decision 8031249234 on #1430). Part 1 (M2-260.2, branch
`m2/ui-job-split-260`) has the proof of the halves and the merge tool. Part 2 is the workflow switch, on a new branch from `main` once
part 1 is merged.

## Done
- The whole change is written and its targeted tests pass at commit `d201d1503639be54b10b4a4a339bfdd5225e350a`, in the history of the part 1 PR
  (#1485: `git fetch origin pull/1485/head` still has it after the squash merge).

## Next (in order)
1. New branch from `main`. Failing tests first. Never check a file out whole from `d201d150`: `main` has changed 4 of the 7 test files since
   (#1463, #1467, #1471), and the old files would drop about 20 of its tests without a failure. Take the change over with a three-way merge:
   `git diff 4588f209 d201d150 -- <files> | git apply --3way`, for `scripts/ci_jobs_fixture.py scripts/test_check_ci_hardening.py
   scripts/test_check_release_smoke.py scripts/test_check_startup_workflow.py scripts/test_check_ui_emulators.py scripts/test_ci_scope.py
   scripts/test_firebase_ts.py`, commit. `4588f209` is the commit of `main` that `d201d150` builds on.
2. The change, the same way: `.github/workflows/ci-slow.yml .github/workflows/ci.yml docs/BRANCH-PROTECTION.md docs/PLAN.md docs/TESTING.md
   scripts/check_ci_hardening.py scripts/check_release_smoke.py scripts/check_startup_workflow.py scripts/check_ui_emulators.py
   scripts/ci_jobs.py scripts/ci_scope.py`. Tried with `git merge-file` against `main` at 0e2b1ffd: conflicts only in `scripts/test_ci_scope.py`,
   `.github/workflows/ci-slow.yml`, `scripts/check_ui_emulators.py` and `scripts/ci_scope.py`.
   New since then, tests first: #1467 put the coverage report and floor of `:core:data` into `ui`. Its description has the steps ("With the `ui`
   split"): both halves run with `-Ptally.deviceCoverage=true` and upload `core/data/build/outputs/code_coverage/`; the final `ui` job downloads
   each by name, so that a missing half fails there, then runs `:core:data:deviceCoverageReport` and `coverage_impact.py --device`. `shard()` in
   `scripts/ui_halves.py` refuses that flag today: let it accept exactly that one. Untried: JaCoCo data merged from two runners.
3. `docs/tasks.toml`: M2-260 `done`. Full `scripts/verify.sh`, push, draft PR.
4. A draft skips the job: ask the orchestrator to mark the PR ready, then read both `ui_halves:` lines (196 and 200 of 396 tests when
   `main` was last merged in; the figures follow the sources) and take the MT1 figures.

## Decisions made
- The test runner splits by hash, no class list: a new class needs no edit, and `ui_halves.py` proves it (implementer).
- One matrix job, `fail-fast: false`; `ui` has `always()`, because GitHub counts a skipped required check as passed (implementer).
- Split into two PRs for size: 712 counted lines together (ORCHESTRATION 7.1).

## Facts that save time
- `merge_ready.settled()` compares times, not ids (round 1 of #1485): a re-run of another job copies `ui` and its parts to new ids. Tag new
  tests of part 2 `trace: M2-260`, on a line of its own; in the files checked out from `d201d150`, those of `ui_halves` are part 1's.
- The pin of `merge_ready.py` is a line of `scripts/hooks/guard.pins` since #1477, not in the guard. Part 2 does not change either file.
- Check on the first real run: the names GitHub gives the three legs (three alike would hide one in `latest_runs`), and that AGP passes
  `numShards` and `shardIndex` on. A mismatch fails the leg in the step "the half ran exactly its own tests".
- For the PR text: after READY, GitHub counts the draft's skipped `ui` as passed until the parts end, so the button or auto-merge could merge
  early; `merge_ready.py` waits (`docs/BRANCH-PROTECTION.md` says so).
- `scripts/test_firebase_ts.py` needs `npm ci --ignore-scripts` in `firebase/`.

## Waiting on the owner
- none
