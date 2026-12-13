# Handoff: M2-31.3 (branch m2/open-list-empty-31-3, PR #879)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Empty open list of wireframe 13, the "You have them all" line, goldens OpenListCollection, OpenListPlain, OpenListEmpty.

## Done
- Failing tests 8e2cb1a; implementation 18a1cf3 (399 counted lines, no PNGs). Pushed, draft PR #879.
- 15 goldens were recorded locally and committed on a local-only branch; they are NOT on the remote (the pre-push guard refuses PNGs without the `golden-update` label, which only the orchestrator adds).

## Next (in order)
1. A review round of #879 (the screenshots CI job fails until the goldens land).
2. After the orchestrator adds `golden-update`: run `scripts/screenshots.sh record`, commit the 15 `app/src/test/screenshots/OpenList{Collection,Plain,Empty}_*.png`, `git push`.
3. Delete this file in the final commit.

## Open findings
none

## Commands to resume
```
git fetch origin m2/open-list-empty-31-3 && git checkout m2/open-list-empty-31-3
scripts/install-hooks.sh
scripts/screenshots.sh record
```

## Facts that save time
- `firebase-rules` fails in this container (emulator cannot bind ::1); unrelated to this PR.
- `scripts/verify.sh --fast` took 37 min here (hook-tests 22 min, firebase-rules 20 min).
