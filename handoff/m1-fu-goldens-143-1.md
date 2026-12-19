# Handoff: M1-143.1 (branch m1/fu-goldens-143-1)

Delete this file in the PR's final commit.

## Goal
Goldens for the create-account (#461) and household (#551) screens, PR #1104.

## Done
- Round 2 fixes (R2-01 FlowRow by measured width, R2-02 full-width error line) pushed at 257056c6; the goldens are held locally again (InviteFailed x4 changed).
- Round 1 fixes (R1-01, R1-02) pushed at ed69c9b2; held local commits 17b96ebb (goldens, tasks.toml), 27f740b0 (handoff), 3f0127da (re-recorded household goldens). Wait for the orchestrator before pushing them.
- Tests commit pushed (failing: no goldens). Goldens commit (40 PNGs, tasks.toml done) is local only: the pre-push golden guard refuses until PR #1104 has the `golden-update` label.
- `scripts/verify.sh --fast` and `scripts/screenshots.sh verify` pass locally.

## Next
1. Orchestrator adds `golden-update` to #1104 (or says how a review round can see the goldens first), then `git push`.

## Commands to resume
```
git fetch origin m1/fu-goldens-143-1 && git checkout m1/fu-goldens-143-1
scripts/install-hooks.sh
scripts/verify.sh --fast
```
