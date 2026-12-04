# Handoff: M1-192 (branch m1/context-guard-192)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Write it when the context hook reminds you (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), commit it, and end the session. The next session starts from this file.

## Goal
Follow-ups #555 (context_guard re-arms after a compaction) and #554 (1M hard stage before autocompaction at 78.4 %), plus the
M1-178 / M1-138 notes in docs/tasks.toml (owner decisions 7403086226 item 3 and 7403202708 on #545).

## Done
- 9527024 failing tests; af5acac fix (1M hard stage 70 %, re-arm, docs and prompt-rule mirrors, tasks.toml rows).
- 8ee45ba failing tests for the self-review margin finding; aaa80df re-arm only below half of the first stage.
- Next commit: the docstring lines containing "threshold" are kept word for word (scripts/guards.sh treats them as check settings).
- Draft PR #560. R1-01 (minor, 200k never re-armed): f1e10de failing tests, d355df0 SessionStart compact hook re-arms.

## Next (in order)
1. Review rounds: fix findings above nit, minors of 30 lines or fewer.
2. Before ready: delete this file in its own commit, set M1-192 status = "done" in docs/tasks.toml, refresh the PR body.
3. WORKER-RESULT comment on the PR, then send_message to the orchestrator session_013srDQgTkRsLwzQXybn6qMP.

## Decisions made
- 1M stages 60 / 70 (84,000 tokens before autocompaction); 200k stays 40 / 60 (implementer, reasons in the PR body).
- Re-arm below half of the first stage (self-review minor: a dip near the stage must not repeat the reminder), plus on
  SessionStart with matcher compact (R1-01: a 200k session's base context stays above half of its 40% stage).
- M1-138: the schema has no parked status, so only the note was added (said in the PR body).

## Open findings
- R1-01 minor fixed, d355df0

## Commands to resume
```
git fetch origin m1/context-guard-192 && git checkout m1/context-guard-192
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `verify.sh --fast` takes about 13 minutes (hook-tests and prompt-rules-tests); run it in the background with a 40-minute limit.
- Single hook test file: `python3 -I -m unittest discover -s scripts/hooks -p test_context_guard.py`.

## Waiting on the owner
- none
