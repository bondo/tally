# Handoff: M2-206 (branch m2/ready-slow-jobs-206)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Marking a PR ready starts only the slow CI jobs (CI speed review, proposal 4: comment 7973387338 on #1207). Row M2-206 in `docs/tasks.toml`.

## State: blocked, no PR yet
Everything is done and pushed **except** removing the five jobs and `ready_for_review` from `.github/workflows/ci.yml`. So the branch
is deliberately red on its own: the five check names exist twice until that step.

1. `scripts/guards.sh` refuses that removal (locally, in pre-push and in CI) with `removed check setting` for two lines of the `pit` job
   that move byte for byte to `ci-slow.yml`: the comment with "same threshold, mutators and targets" and the step name
   `mutation tests (PIT on core/domain, threshold 80; M1-05, M1-213.5)`. The rule knows moves into build-logic and reformats, not a
   move between workflow files. Changing the rule is a gate change, so it needs a decision. Recommended: a small PR of its own that lets a
   line removed from `ci.yml` pass when the same diff adds it, copy for copy, to `ci-slow.yml`, with allow and deny tests in
   `scripts/hooks/test_guards_sh.py`.
2. Counted size is about 1,100 lines (split at 500, guard at 600). About 416 are the move itself (delete plus add). Recommended:
   `big-pr` (orchestrator only, docs/ORCHESTRATION.md §1.1). A split by job groups is possible, two PRs of about 500 each; ready would
   keep repeating the quick jobs until the second merges.

## Next (in order)
1. After both decisions, merge `main` (merge commit).
2. In `ci.yml`: delete the jobs `pit`, `firebase`, `ui`, `screenshots` and `release-smoke` with the comment lines right above each key
   (each block runs to the next job's comment or key; `firebase-tooling` and its comment stay); take `ready_for_review` out of
   `on.pull_request.types`; replace the header comment's one line with:
   `# 7956734919 (M2-165), M2-206: firebase, pit, release-smoke, screenshots and ui are in ci-slow.yml, which marking a PR ready starts;`
   `# this file does not run again then, so there is no ready_for_review here. Labels restart only guards.yml.`
3. Set M2-206 to `done`, delete this file, run `scripts/verify.sh`, push, open the draft PR.

## Verified (with step 2 applied, before the push)
- Parsed jobs of `ci.yml` plus `ci-slow.yml` equal `main`'s jobs exactly; no job in both files.
- Full `scripts/verify.sh`, then fixes: its failures were `guards` (above), the trace tags and 7 hook tests (a comment edit broke the
  SHA-256 pin of `merge_ready.py`). The last two are fixed and their tests rerun; the full run was not repeated.
- Self-review by a verifier: 1 major, 4 minor, 3 nit; all fixed or stated in the docs (nit 8, comments inside moved jobs, left as is).

## Decisions made
- `ci-slow.yml` has its own concurrency group. Consequence (docs/BRANCH-PROTECTION.md section 4): during a burst of merges `ci.yml` and
  `ci-slow.yml` can test different commits, so no Play build until merging pauses.
- `scripts/merge_ready.py` keeps its old comment ("ci.yml skips"): the PreToolUse guard pins its bytes.
- No repository setting changes: required checks are job names.

## For the PR body (MT1)
Before: quick jobs of `ci.yml` repeated per READY, median 26.8 runner minutes (mean 25.5, min 13.9, max 43.3; 30 READY runs,
2026-12-22 to 23; mostly `tasks` 9.0, `unit` 7.8, `static` 5.8). After: 0 expected; not measurable before the merge.
