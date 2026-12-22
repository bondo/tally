# Handoff: M2-135 (branch m2/drop-prompt-rules-135, PR #1242)

Delete this file and `m2-drop-prompt-rules-135.patch` in the PR's final commit.

## Goal
M2-135, first part of finding C-01 (comment 7929133630 on #1207): delete the prompt-wording checker, keep a short check for the two
label lists and the stale state-file names of ORCHESTRATION F14.

## Done
- Failing tests e445027, `scripts/check_prompt_labels.py` 9c4f28e; both pushed. Draft PR #1242; its body lists the behaviour rules lost.
- The deletion, callers, docs and task rows (M2-135 done, M2-135.1 todo): finished, **not pushed**, `guards.sh` refuses them.
  On that tree the full `scripts/verify.sh` passed 129 steps, none skipped; only `guards` failed.

## Next (in order)
1. Wait for the decision on the guard (below). Do not get around it.
2. Rebuild the change (command below), run `scripts/verify.sh`, run the verifier subagent (not run yet), push, refresh the PR body.

## Decisions made
- `scripts/shard_tests.py` and its test are deleted too: only `test_prompt_rules.py` used them (implementer).
- The stale-name ban now covers every role prompt, not only the orchestrator's (implementer).

## Open findings
- None; no review round yet.

## Commands to resume
```
git fetch origin m2/drop-prompt-rules-135 && git checkout m2/drop-prompt-rules-135
scripts/install-hooks.sh
git rm scripts/prompt_rules.py scripts/test_prompt_rules.py scripts/shard_tests.py scripts/test_shard_tests.py
git apply --index --3way handoff/m2-drop-prompt-rules-135.patch
```

## Facts that save time
- Refused: 37 `removed check setting:` lines, all in the two deleted checker files (18 and 19), each with the word "threshold".
  No label or env switch covers this check, so CI's `guards` job fails on it too.
- Size: 9,969 counted lines; CI allows 600, or 1,500 with `big-pr`.
- The patch is cut from 9c4f28e. After a merge of `main`, check that `--3way` left no conflict.
- Needs `TALLY_TASK=tooling`.

## Waiting on the owner
- PR #1242: the guard decision.
