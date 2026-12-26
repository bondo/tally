# Handoff: M2-367 (branch m2/sign-in-form-stays-367)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Task M2-367: sign-in forms stay until the app leaves them, and the email goes along to Reset password. The row is in PR #1664.

## Done
- Both parts, test-first; head before this file is 517867e. All app unit tests pass; the pre-push unit tests passed.
- `scripts/verify.sh --fast` on 517867e: 909 s, only `trace` and `trace-tests` fail (M2-367, AUTH-07.5 and AUTH-08.5 arrive with #1664).
- Verifier self-review of 6432886: 1 major (carried email survived a sign-out) and minors 2 and 3, fixed in 517867e. The fix is not re-verified.

## Next (in order)
1. No PR yet: 535 counted lines, above 500 (ORCHESTRATION §7.1). The orchestrator decides: split, or open as one.
2. When #1664 is merged: merge `main`, set the row `done` in `docs/tasks.toml`, delete this file.
3. Open the draft PR with the template, record verify times, post WORKER-RESULT on it.

## Decisions made
- Split offered to the orchestrator, if wanted: (A) forms stay until left; (B) email carried to and from Reset password, on top of A.

## Open findings
- Self-review nit 4, accepted and noted in KDoc: a recreation during the leave animation skips `screenLeft()`.
- Self-review nit 5, open: the rotation check covers only the email form.

## Commands to resume
```
git fetch origin m2/sign-in-form-stays-367 && git checkout m2/sign-in-form-stays-367
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `verify.sh --fast` takes about 15 minutes here, longer than one foreground command: run it in the background.
