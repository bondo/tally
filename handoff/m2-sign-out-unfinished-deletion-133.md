# Handoff: M2-133 / PR #1251 (branch m2/sign-out-unfinished-deletion-133)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Sign-out names an unfinished account deletion and offers to finish it (P-03, #1207 comment 7929242114).

## Done
- Code, strings en+da, tests, the screenshot test `SignOutQuestionScreenshotTest`, the task row (status done).
- Verifier self-review: no blocker or major; fixed the wait for unsent changes, the wording, KDoc, an offline test.

## Next (in order)
1. The six goldens `app/src/test/screenshots/SignOutDeletionUnfinished_{en,da}_{light,dark}.png`,
   `..._da_light_font200.png`, `..._en_dark_font200.png`: the pre-push guard wants the `golden-update` label
   (added by the orchestrator only). Then: `scripts/screenshots.sh record`, commit the six files with this
   file's deletion, `git push`.

## Decisions made
- "Sign out anyway" in the deletion question runs the normal sign-out, so unsent changes are still asked about.
- "Finish deletion" opens the normal Delete account flow; no new deletion state (C-09 comes later).
- The text says what stays ("your account is not deleted") instead of "cancelled", which reads badly above "Cancel".
- The task row sits in `# slot 3`, not beside M2-125: `scripts/tasks.py validate` requires it.
