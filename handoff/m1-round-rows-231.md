# Handoff: M1-231 round_rows.py (branch m1/round-rows-231)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
`scripts/round_rows.py` writes the `metrics:round` rows and the PR review table from the findings comments; the findings parser moves out of
`spawn_msg.py` into one shared module (docs/tasks.toml M1-231; docs/proposals/scripts-over-agents.md section 2, #802).

## Done
- 5c28ec5 failing tests first (`scripts/test_round_rows.py`, wired into `scripts/verify.sh` as `round-rows-tests`).
- 9bce4c9 `scripts/findings.py` (strict and lenient parser, deferral links, `fetch_list`, `read_json`), `scripts/round_rows.py`, `spawn_msg.py` reads
  the shared module (its 97 tests still pass), ORCHESTRATION 6.2 and 6.4 point at the script. 40 new tests pass, ruff and mypy clean.
- No PR is open: the diff is 853 changed lines (findings.py 198, round_rows.py 158, spawn_msg.py 122, tests 370), over the 500 split threshold
  and the 600 CI guard.

## Next (in order)
1. Orchestrator decides the split. Proposal: PR A = `findings.py` + the `spawn_msg.py` refactor + the `ParserTest` cases (about 400 lines);
   PR B = `round_rows.py` + its tests + `verify.sh` step + ORCHESTRATION 6.2 and 6.4 (about 460 lines), on top of A.
2. A session with `TALLY_TASK=tooling` still has to make the process-file edits this session may not: `agents/prompts/session-sweep.md` (archive mode:
   after `session-row`, run `python3 -I scripts/round_rows.py --pr N --batch B` for an archived reviewer and add its blocks to the same comment),
   `agents/prompts/implementer.md` line 12 (refresh the table with `round_rows.py --pr N --table`), and `.github/workflows/ci.yml` (a step for
   `python3 -I scripts/test_round_rows.py` after the spawn_msg.py step). `scripts/test_prompt_rules.py` / `test_session_sweep.py` may pin the old prompt text.
   Split accepted by the orchestrator (#134): PR A (`findings.py`, the `spawn_msg.py` refactor and their tests; M1-231 stays `todo`) merges first;
   PR B (this branch's `round_rows.py`, `verify.sh` step, ORCHESTRATION 6.2/6.4) goes to a fresh tooling-environment implementer from this file after A merges.
   PR B's three process-file edits: `agents/prompts/session-sweep.md` (archive mode), `agents/prompts/implementer.md` (line 12, the table refresh) and
   `.github/workflows/ci.yml` (a step for `scripts/test_round_rows.py`, and for PR A's parser test script). Tests that may pin the old prompt text:
   `scripts/test_session_sweep.py` and `scripts/test_prompt_rules.py` (run `scripts/verify.sh` after the prompt edits).
3. Set `status = "done"` for M1-231 in docs/tasks.toml in the last PR, and delete this file.

## Decisions made
- A round's counts are its own findings (id round = block round); `disputed`/`withdrawn`/`deferred` use the latest status; a finding linked to an
  issue by a decision comment or the PR body list counts as deferred (the round JSON stays `open` after ready_deferred). Reason: ORCHESTRATION 6.2 and FOLLOW-UPS 4.
- Strict mode refuses a malformed block, a missing `created_at`, `verdict` or `findings`, and a bad `session:` line; a missing `session:` line is an empty field.
- `reviewer_session` of a round with a reviewer and a second reviewer comment is the first comment's.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m1/round-rows-231 && git checkout m1/round-rows-231
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `scripts/verify.sh --fast` takes several minutes; run it in the background and read its output file.
- orch_wake.py's `_need`/`_pages` are reused for the REST calls; `findings.fetch_list` is the paged list reader.

## Waiting on the owner
- none
