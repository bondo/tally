# Handoff: Fix main, DeleteRequiredPassword goldens (branch fix/delete-required-password-goldens)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Main's CI `screenshots` job is red at 2a19a65 (#715 merge). Cause: #715 recorded the 5 DeleteRequiredPassword goldens before #712 (16b456c) moved the password prompt's label above the field in DeleteAccountDialogs.kt. Incident: #720 comment 7532415389. Failing job: https://github.com/bondo/tally/actions/runs/48160879626/job/147812935413

## Done
- The 5 goldens are re-recorded from origin/main (b9f885e), no code change, kept in a local commit (not pushed: the pre-push golden guard needs `golden-update` on an open PR). Cases: DeleteRequiredPassword_en_light, en_dark, da_light, da_dark, da_light_font200. Checked by eye: label above the field, Danish 200 % shows its last line. The other 10 DeleteRequired* goldens are untouched.

## Next (in order)
1. Review round re-records the 5 in a throwaway worktree and compares.
2. Orchestrator adds `golden-update`.
3. Implementer pushes the goldens commit (same PNGs) and removes this file in that push.

## Commands to resume
```
scripts/install-hooks.sh
./gradlew :app:recordRoborazziDebug --tests '*DeleteAccountRequiredDialogsScreenshotTest'
```

## Facts that save time
- No task row needed. Test-first is met by the failing CI job on main.
