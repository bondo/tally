# Handoff: M1-131 launcher icon 04-4 (branch m1/launcher-icon-131, PR 428)

Delete this file in the PR's final commit.

## Goal
Adaptive launcher icon, monochrome layer and in-app Overhang mark (owner decisions 7242783951, 7243432828 item 1), with goldens.

## Done
- Tests first 0df1fe3, ed06006; implementation 8f6158e (pushed). Draft PR 428 open.
- Goldens are NOT pushed: the pre-push guard needs the golden-update label. They were recorded in local commit eec27ed (local branch goldens-wait, lost if the container is reclaimed).

## Next (in order)
1. After the orchestrator adds the golden-update label to PR 428: `git cherry-pick eec27ed` (or, if gone, `scripts/screenshots.sh record` and commit the 4 LauncherIcon_*.png and 5 SignInScreen_*.png), then plain `git push`.
2. Run the full `scripts/verify.sh` once (last full run was before the check_screenshots change).
3. Review round fixes if any.

## Decisions made
- scripts/check_screenshots.py now expects the fixed LauncherIcon_* golden set (tests first); flagged in the PR body.

## Facts that save time
- A commit through the pre-commit hook takes about 5 min; run it in the background.
