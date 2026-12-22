# Handoff: M2-135 (branch m2/drop-prompt-rules-135, PR #1242)

Delete this file and `m2-drop-prompt-rules-135.patch` in the PR's final commit.

## Goal
M2-135, first part of finding C-01 (comment 7929133630 on #1207): delete the prompt-wording checker, keep a short check for the two
label lists and the stale state-file names of ORCHESTRATION F14.

## Done
- Failing tests e445027, `scripts/check_prompt_labels.py` 9c4f28e; both pushed. Draft PR #1242; its body lists the behaviour rules lost.
- The deletion, callers, docs and task rows (M2-135 done; M2-135.1 and M2-135.2 todo): in the patch, **not pushed** (guard).
- On the tree the patch rebuilds: `guards.sh` flags only the 37 lines of the two files; test_shard_tests, test_check_prompt_labels,
  test_verify_steps, test_ci_scope, test_lint_python, lint_python.sh, docs_check and tasks validate pass. **No full `verify.sh` on it.**
  (The earlier variant, which also deleted the shard runner, passed every full-verify step but `guards`.)

## Next (in order)
1. Once #1259 (M2-144, the guard change) is merged, merge `main` (merge commit). Do not get around the guard.
2. Rebuild (commands below), full `scripts/verify.sh`, verifier subagent (not run yet), push, refresh the PR body.

## Decisions made
- Guard: M2-144 / #1259 makes `guards.sh` and `pr_size.py` leave out the whole-file deletion of exactly `prompt_rules.py` and
  `test_prompt_rules.py` (orchestrator `session_013srDQhxFTNqoLDUgs24ubz`, named on #1088).
- Size: split instead of `big-pr` (same orchestrator): the shard runner stays here and row M2-135.2 deletes it. Its tests of
  `test_prompt_rules.py` had to go from `scripts/test_shard_tests.py`; the runner, mypy.ini and `run_hook_tests.py` are untouched.
- The stale-name ban now covers every role prompt, not only the orchestrator's (implementer).

## Open findings
- None; no review round yet.

## Commands to resume
```
git fetch origin m2/drop-prompt-rules-135 && git checkout m2/drop-prompt-rules-135
scripts/install-hooks.sh
git rm scripts/prompt_rules.py scripts/test_prompt_rules.py
git apply --index --3way handoff/m2-drop-prompt-rules-135.patch
```

## Facts that save time
- Refused without M2-144: 37 `removed check setting:` lines (the word "threshold"), all in the two deleted files.
- Size: 9,623 counted lines, 9,157 of them the two files: 466 once #1259 leaves them out (limit 600).
- The patch is cut from 9c4f28e. It applies cleanly after merging `main` as of b464d36a (checked), not on `main` alone.
- Needs `TALLY_TASK=tooling`.

## Waiting on the owner
- Nothing.
