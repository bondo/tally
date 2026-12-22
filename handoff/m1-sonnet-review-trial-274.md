# Handoff: M1-274 / PR #1212 (branch m1/sonnet-review-trial-274)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-274, the Sonnet review trial (spec: decision comment 7928611659 on #1088; home: ORCHESTRATION 7.2.4). Now: fix round 1.

## Done
- All four items built, pushed at `a2a8245`, draft PR #1212; full `verify.sh` ran once before the first push.
- Review round 1: findings comment 7931336922, `changes_requested`, batch 1. No fix started (context was 32%).

## Next (in order)
1. Merge origin/main (merge commit, no force).
2. R1-01, R1-02, R1-03: failing test first, then the fix. R1-04 alongside.
3. Delete this file, push, post the full WORKER-RESULT on #1212.
- Limit: under 500 counted lines (431 at `a2a8245`). If it would go over, stop and tell orchestrator #182 (session_013srDQiWHHRgd4RYwsuGGc9), which also gets blocking messages.

## Open findings
- R1-01 minor open, `scripts/orch_wake.py:591-595`, `scripts/pr_next.py:142-144`: check rounds skew the cap and batch offset (cases A and B in the comment). Then drop 7.2.4's "even if `pr_next.py` names the owner".
- R1-02 minor open, `scripts/test_pr_next.py`: `OPUS_CHECK = False` fails three tests. Patch it to True in `SonnetTrialTests.setUp`, drop the `assertIs`.
- R1-03 minor open, `scripts/spawn_msg.py`: a plan review (`docs/milestones/*.md`) gets `reviewer-sonnet`. Either the script picks `reviewer` with no trial line, or 7.2.4 says it is spawned by hand (fewer lines).
- R1-04 nit open: `# trace: M1-274` on `TrialFactsTests`, `SonnetTrialTests`, `SonnetTrialTest`.

## Facts that save time
- R1-01, untested idea: B needs the number of check rounds of the current batch as a new fact (also in `pr_next.KEYS`; `test_orch_wake` compares the key sets). Checks of earlier batches must not be subtracted from `batch_round`.
- Tests: `python3 -I scripts/test_{spawn_msg,pr_next,orch_wake}.py` (orch_wake takes about 100 s). Lint: `scripts/lint_python.sh`; format: `ruff format` (`test_ruff_format_chunk6.py` covers spawn_msg and test_pr_next; do not reformat other test files).
- A new role in `roles.yaml` also goes in `scripts/hooks/test_wiring.py` `NEW_ROLES`.
- Full `verify.sh` takes about 50 min; a push that changes hook-test inputs runs them for about 8 min or more. Run both in the background.
