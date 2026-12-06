# Handoff: M2-02 AI features proposal (branch m2/ai-features-proposal-02)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Task M2-02: the proposal doc `docs/proposals/ai-features.md` for the owner, plus M2-02 set to done in
`docs/tasks.toml`. Draft PR #634.

## Done
- 5a68c60: the proposal doc; `scripts/verify.sh --fast` green.

## Next (in order)
1. When the parallel status-sync PR (it removes `milestone:M1` from M2-02's `depends_on`, owner decision 7453732821
   item 2 on #593) has merged: merge `origin/main` into the branch with a merge commit, set M2-02 `status = "done"`
   and `pr = 634`, run `scripts/verify.sh --fast`, push. Do not edit `depends_on` yourself.
2. Fix rounds from reviewers as they come; refresh the PR body (Scope, review table).

## Decisions made
- Status left `todo` for now: `scripts/tasks.py validate` refuses `done` while M2-02 depends on `milestone:M1`
  (M1-155 todo).

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/ai-features-proposal-02 && git checkout m2/ai-features-proposal-02
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- ai.google.dev (Gemini pricing and terms) is not reachable from the session network; the doc marks those figures
  as illustrative and makes checking them an owner action (O3).
- A backticked repo-like path that does not exist (the app config document's path) fails `scripts/docs_check.py`.
